package app.lunatv.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class M3uHttpLoaderTest {
    private val playlist = "#EXTM3U\n#EXTINF:-1,Channel\nstream.ts\n"
    private fun failure(reason: M3uLoadFailure, run: () -> Unit): M3uLoadException {
        try { run(); throw AssertionError("Expected failure") }
        catch (e: M3uLoadException) { assertEquals(reason, e.reason); return e }
    }
    private fun gzip(value: String): ByteArray = ByteArrayOutputStream().let { bytes ->
        GZIPOutputStream(bytes).use { it.write(value.toByteArray(Charsets.UTF_8)) }
        bytes.toByteArray()
    }

    @Test fun progressReportsActualReceivedBytesAndPreservesParsedEntries() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(playlist))
            val progress = mutableListOf<Long>()
            val entries = mutableListOf<M3uChannel>()
            val result = M3uHttpLoader().newLoad(server.url("/list.m3u8").toString())
                .executeWithProgress({ progress.add(it) }) { entries.add(it) }
            assertEquals(1, result.entries)
            assertEquals(1, entries.size)
            assertEquals(playlist.toByteArray(Charsets.UTF_8).size.toLong(), progress.last())
            assertTrue(progress.zipWithNext().all { (a, b) -> b > a })
        }
    }

    @Test fun followsSameOriginRedirectAndUsesFinalUrlForRelativeEntries() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final/list.m3u"))
            server.enqueue(MockResponse().setBody(playlist))
            val channels = mutableListOf<M3uChannel>()
            val result = M3uHttpLoader().newLoad(server.url("/old").toString(), mapOf("Authorization" to "Bearer secret", "User-Agent" to "Custom")).execute { channels.add(it) }
            assertEquals(1, result.entries)
            assertEquals(server.url("/final/stream.ts").toString(), channels.single().url)
            assertEquals("Bearer secret", server.takeRequest().getHeader("Authorization"))
            val redirected = server.takeRequest()
            assertEquals("Bearer secret", redirected.getHeader("Authorization"))
            assertEquals("Custom", redirected.getHeader("User-Agent"))
        }
    }

    @Test fun originChangeStripsCredentialsAndDoesNotRestoreThemOnReturn() {
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.enqueue(MockResponse().setResponseCode(302).setHeader("Location", second.url("/next")))
                second.enqueue(MockResponse().setResponseCode(302).setHeader("Location", first.url("/returned/list.m3u")))
                first.enqueue(MockResponse().setBody(playlist))
                M3uHttpLoader().newLoad(first.url("/start?token=secret").toString(),
                    mapOf("Cookie" to "session=secret", "Authorization" to "Bearer secret", "Referer" to "https://private.test/?secret")).execute {}
                val original = first.takeRequest()
                assertEquals("session=secret", original.getHeader("Cookie"))
                for (request in listOf(second.takeRequest(), first.takeRequest())) {
                    assertNull(request.getHeader("Cookie"))
                    assertNull(request.getHeader("Authorization"))
                    assertNull(request.getHeader("Referer"))
                }
            }
        }
    }

    @Test fun readsHeaderGzipAndUndeclaredGzipWithIndependentExpansionLimit() {
        MockWebServer().use { server ->
            val zipped = gzip(playlist)
            for (declare in listOf(true, false)) {
                val response = MockResponse().setBody(Buffer().write(zipped))
                if (declare) response.setHeader("Content-Encoding", "gzip")
                server.enqueue(response)
                assertEquals(1, M3uHttpLoader().newLoad(server.url("/list.gz").toString()).execute {}.entries)
            }
            val large = "#EXTM3U\n#EXTINF:-1," + "A".repeat(4096) + "\nhttps://cdn.test/live\n"
            val compressed = gzip(large)
            assertTrue(compressed.size < 256)
            server.enqueue(MockResponse().setBody(Buffer().write(compressed)).setHeader("Content-Encoding", "gzip"))
            failure(M3uLoadFailure.DECODED_LIMIT) {
                M3uHttpLoader(limits = M3uHttpLimits(maxWireBytes = 1024, maxDecodedBytes = 256))
                    .newLoad(server.url("/bomb.gz").toString()).execute {}
            }
        }
    }

    @Test fun boundsKnownAndChunkedWireBytesAndRejectsUnsupportedEncoding() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(playlist))
            failure(M3uLoadFailure.WIRE_LIMIT) {
                M3uHttpLoader(limits = M3uHttpLimits(maxWireBytes = 16)).newLoad(server.url("/known").toString()).execute {}
            }
            server.enqueue(MockResponse().setChunkedBody(playlist, 5))
            failure(M3uLoadFailure.WIRE_LIMIT) {
                M3uHttpLoader(limits = M3uHttpLimits(maxWireBytes = 16)).newLoad(server.url("/chunked").toString()).execute {}
            }
            server.enqueue(MockResponse().setBody(playlist).setHeader("Content-Encoding", "br"))
            failure(M3uLoadFailure.UNSUPPORTED_ENCODING) { M3uHttpLoader().newLoad(server.url("/br").toString()).execute {} }
        }
    }

    @Test fun httpErrorsEmptyHtmlMalformedUtf8AndHlsNeverReturnSuccess() {
        MockWebServer().use { server ->
            for (status in listOf(401, 403, 429, 500)) {
                server.enqueue(MockResponse().setResponseCode(status).setBody("private secret"))
                val error = failure(M3uLoadFailure.HTTP) { M3uHttpLoader().newLoad(server.url("/secret").toString()).execute {} }
                assertEquals(status, error.httpCode)
                assertFalse(error.toString().contains("secret"))
                assertNull(error.cause)
            }
            server.enqueue(MockResponse().setBody("#EXTM3U\n"))
            failure(M3uLoadFailure.EMPTY_PLAYLIST) { M3uHttpLoader().newLoad(server.url("/empty").toString()).execute {} }
            server.enqueue(MockResponse().setBody("<html>login required</html>"))
            failure(M3uLoadFailure.INVALID_PLAYLIST) { M3uHttpLoader().newLoad(server.url("/html").toString()).execute {} }
            server.enqueue(MockResponse().setBody(Buffer().writeUtf8("#EXTM3U\n").writeByte(0xff)))
            failure(M3uLoadFailure.INVALID_PLAYLIST) { M3uHttpLoader().newLoad(server.url("/utf8").toString()).execute {} }
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:5\n"))
            val hls = failure(M3uLoadFailure.INVALID_PLAYLIST) { M3uHttpLoader().newLoad(server.url("/hls").toString()).execute {} }
            assertEquals(M3uFailure.HLS_MANIFEST, hls.parseReason)
        }
    }

    @Test fun partialResponseCannotBePublishedEvenWhenItsFragmentParses() {
        MockWebServer().use { server ->
            for (status in listOf(206, 200)) {
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Range", "bytes 0-39/5000").setBody(playlist))
                var callbacks = 0
                val error = failure(M3uLoadFailure.PARTIAL_RESPONSE) {
                    M3uHttpLoader().newLoad(server.url("/partial").toString()).execute { callbacks++ }
                }
                assertEquals(status, error.httpCode)
                assertEquals(0, callbacks)
                assertEquals("no-cache", server.takeRequest().getHeader("Cache-Control"))
            }
        }
    }

    @Test fun redirectLimitAndUnsafeSourcesFailWithoutLeakingUrls() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/loop"))
            failure(M3uLoadFailure.REDIRECT) {
                M3uHttpLoader(limits = M3uHttpLimits(maxRedirects = 0)).newLoad(server.url("/loop").toString()).execute {}
            }
        }
        for (url in listOf("file:///private", "https://user:secret@private.test/list", "https://private.test/list#secret")) {
            val error = failure(M3uLoadFailure.INVALID_SOURCE) { M3uHttpLoader().newLoad(url) }
            assertFalse(error.toString().contains("secret"))
            assertFalse(error.toString().contains("private.test"))
        }
        failure(M3uLoadFailure.INVALID_SOURCE) { M3uHttpLoader().newLoad("https://provider.test/list", mapOf("Cookie" to "x\r\nsecret")) }
        failure(M3uLoadFailure.INVALID_SOURCE) { M3uHttpLoader().newLoad("https://provider.test/list", mapOf("Host" to "other.test")) }
    }

    @Test fun cancellationAbortsBlockedRequestAndOperationIsSingleUse() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val operation = M3uHttpLoader().newLoad(server.url("/blocked?secret").toString())
            val executor = Executors.newSingleThreadExecutor()
            try {
                val future = executor.submit(Callable { operation.execute {} })
                assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                operation.cancel()
                try { future.get(3, TimeUnit.SECONDS); fail("Expected cancellation") }
                catch (e: ExecutionException) { assertTrue(e.cause is CancellationException); assertFalse(e.cause.toString().contains("secret")) }
                try { operation.execute {}; fail("Expected single-use failure") }
                catch (e: IllegalStateException) { assertFalse(e.message.orEmpty().contains("secret")) }
            } finally { executor.shutdownNow() }
        }
    }

    @Test fun totalTimeoutAndDisconnectDoNotProducePartialSuccess() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            failure(M3uLoadFailure.NETWORK) {
                M3uHttpLoader(limits = M3uHttpLimits(totalTimeoutMs = 300)).newLoad(server.url("/slow").toString()).execute {}
            }
            val body = "#EXTM3U\n" + ("#EXTINF:-1,One\nhttps://cdn.test/live\n".repeat(100))
            server.enqueue(MockResponse().setBody(body).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            failure(M3uLoadFailure.NETWORK) { M3uHttpLoader().newLoad(server.url("/truncated").toString()).execute {} }
        }
    }

    @Test fun declaredLegacyCharsetWorksAndStagingFailuresAreNotMisclassified() {
        MockWebServer().use { server ->
            val text = "#EXTM3U\n#EXTINF:-1,Новости\nhttps://cdn.test/live\n"
            server.enqueue(MockResponse().setBody(Buffer().write(text.toByteArray(charset("windows-1251"))))
                .setHeader("Content-Type", "audio/x-mpegurl; charset=windows-1251"))
            var name = ""
            M3uHttpLoader().newLoad(server.url("/legacy").toString()).execute { name = it.name }
            assertEquals("Новости", name)
            server.enqueue(MockResponse().setBody(playlist))
            val storageError = IOException("storage")
            try {
                M3uHttpLoader().newLoad(server.url("/callback").toString()).execute { throw storageError }
                fail("Expected staging failure")
            } catch (e: IOException) { assertSame(storageError, e) }
        }
    }

    @Test fun cancelBeforeStartMakesNoRequestAndAllOperationStringsAreRedacted() {
        MockWebServer().use { server ->
            val loader = M3uHttpLoader()
            val operation = loader.newLoad(server.url("/list?token=secret").toString(), mapOf("Cookie" to "secret"))
            assertFalse(loader.toString().contains("secret"))
            assertFalse(operation.toString().contains("secret"))
            operation.cancel()
            try { operation.execute {}; fail("Expected cancellation") }
            catch (_: CancellationException) { assertEquals(0, server.requestCount) }
        }
    }
}
