package app.lunatv.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class XmltvHttpLoaderTest {
    private val from = XmltvTime.parse("20261206120000")!!
    private val xml = """<tv><programme channel="one" start="20261206120000" stop="20261206130000"><title>News</title></programme></tv>"""

    @Test fun gzipByMagicAndRelativeRedirect() {
        MockWebServer().use { server ->
            val bytes = ByteArrayOutputStream()
            GZIPOutputStream(bytes).use { it.write(xml.toByteArray()) }
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/guide"))
            server.enqueue(MockResponse().setBody(Buffer().write(bytes.toByteArray())))
            val result = mutableListOf<XmltvProgramme>()
            val stats = XmltvHttpLoader().newLoad(server.url("/first").toString())
                .execute(setOf("one"), from, from + 7200000L, onProgramme = { result.add(it) })
            assertEquals(1, stats.emitted)
            assertEquals("News", result.single().title)
            assertEquals("/guide", server.takeRequest().let { server.takeRequest().path })
        }
    }

    @Test fun rejectsPartialResponseAndWireLimit() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).setBody(xml))
            server.enqueue(MockResponse().setBody(xml))
            val url = server.url("/guide").toString()
            assertThrows(IOException::class.java) {
                XmltvHttpLoader().newLoad(url).execute(setOf("one"), from, from + 7200000L) {}
            }
            assertThrows(IOException::class.java) {
                XmltvHttpLoader(XmltvHttpLimits(maxWireBytes = 10)).newLoad(url)
                    .execute(setOf("one"), from, from + 7200000L) {}
            }
        }
    }

    @Test fun preCanceledDoesNotFetch() {
        MockWebServer().use { server ->
            val load = XmltvHttpLoader().newLoad(server.url("/guide").toString())
            load.cancel()
            assertThrows(CancellationException::class.java) {
                load.execute(setOf("one"), from, from + 7200000L) {}
            }
            assertEquals(0, server.requestCount)
        }
    }
    @Test fun reportsWireBytesAndSafeHttpFailure() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(xml))
            server.enqueue(MockResponse().setResponseCode(403).setBody("secret"))
            val progress = mutableListOf<XmltvTransferProgress>()
            val url = server.url("/guide?token=secret").toString()
            XmltvHttpLoader().newLoad(url).execute(null, from, from + 7200000L,
                onProgress = { progress.add(it) }) {}
            assertEquals(0L, progress.first().receivedBytes)
            assertEquals(xml.toByteArray().size.toLong(), progress.last().receivedBytes)
            assertEquals(200, progress.last().httpCode)
            val error = assertThrows(XmltvLoadException::class.java) {
                XmltvHttpLoader().newLoad(url).execute(null, from, from + 7200000L) {}
            }
            assertEquals(XmltvFailure.HTTP_STATUS, error.reason)
            assertEquals(403, error.httpCode)
            assertFalse(error.toString().contains("secret"))
        }
    }
    @Test fun downloadFinishesBeforeAnyProgrammeCallbackAndSpoolIsRemoved() {
        val directory = java.nio.file.Files.createTempDirectory("luna-epg-test").toFile()
        try {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(xml))
                server.enqueue(MockResponse().setBody("<tv>"))
                val url = server.url("/guide").toString()
                var downloaded = false
                val result = XmltvHttpLoader().newLoad(url).execute(null, from, from + 7200000,
                    spoolDirectory = directory, onDownloaded = { downloaded = true }) {
                        assertTrue(downloaded)
                    }
                assertEquals(1, result.emitted)
                assertTrue(directory.listFiles()!!.isEmpty())
                assertThrows(XmltvLoadException::class.java) {
                    XmltvHttpLoader().newLoad(url).execute(null, from, from + 7200000,
                        spoolDirectory = directory) {}
                }
                assertTrue(directory.listFiles()!!.isEmpty())
            }
        } finally { directory.deleteRecursively() }
    }
    @Test fun activeParsingIsNotLimitedByTotalElapsedTime() {
        var now = 0L
        val watchdog = XmltvProgressWatchdog(180_000) { now }
        repeat(40 * 60) {
            now += 1_000_000_000L
            watchdog.check()
            watchdog.progress()
        }
        now += 179_999_000_000L
        watchdog.check()
        now += 1_000_000L
        val failure = assertThrows(XmltvLoadException::class.java) { watchdog.check() }
        assertEquals(XmltvFailure.TIMEOUT, failure.reason)
    }
    @Test fun channelIconsResolveAgainstFinalFeedUrlAndRejectUnsafeSchemes() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/epg/guide.xml"))
            server.enqueue(MockResponse().setBody("""<tv>
                <channel id="one"><display-name>One</display-name><icon src="logos/one.png"/></channel>
                <channel id="two"><icon src="file:///tmp/icon.png"/></channel>
                <programme channel="one" start="20261206120000" stop="20261206130000">
                <title>News</title><icon src="/programme.png"/></programme></tv>"""))
            val channels = mutableListOf<XmltvChannel>()
            XmltvHttpLoader().newLoad(server.url("/first").toString())
                .execute(null, from, from + 7200000L, onChannel = { channels.add(it) }) {}
            assertEquals(2, channels.size)
            assertEquals(server.url("/epg/logos/one.png").toString(), channels[0].icon)
            assertNull(channels[1].icon)
            assertEquals(2, server.requestCount)
        }
    }

}
