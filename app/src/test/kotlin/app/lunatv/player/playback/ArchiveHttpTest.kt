package app.lunatv.player.playback

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ArchiveHttpTest {
    private fun request(url: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer test")
        .header("Cookie", "private=test")
        .header("Referer", "https://private.test/")
        .header("Origin", "https://private.test")
        .header("User-Agent", "Provider Agent")
        .header("X-Provider", "private").build()

    @Test fun directChildrenAndRedirectsNeverReceiveProviderHeadersAcrossOrigins() {
        MockWebServer().use { origin ->
            MockWebServer().use { other ->
                origin.start()
                other.start()
                val root = origin.url("/archive.m3u8").toString()
                val client = ArchiveHttp.client(root, setOf("X-Provider"))
                val child = other.url("/segment.ts").toString()
                origin.enqueue(MockResponse().setResponseCode(302).addHeader("Location", child))
                other.enqueue(MockResponse().setBody("ok"))
                client.newCall(request(root)).execute().use { assertTrue(it.isSuccessful) }
                val first = origin.takeRequest()
                assertEquals("Bearer test", first.getHeader("Authorization"))
                assertEquals("private=test", first.getHeader("Cookie"))
                assertEquals("private", first.getHeader("X-Provider"))
                val redirected = other.takeRequest()
                for (name in listOf("Authorization", "Cookie", "Referer", "Origin", "X-Provider"))
                    assertNull(redirected.getHeader(name))
                assertEquals("LunaTV", redirected.getHeader("User-Agent"))

                other.enqueue(MockResponse().setBody("ok"))
                client.newCall(request(child)).execute().use { assertTrue(it.isSuccessful) }
                val direct = other.takeRequest()
                for (name in listOf("Authorization", "Cookie", "Referer", "Origin", "X-Provider"))
                    assertNull(direct.getHeader(name))
                assertEquals("LunaTV", direct.getHeader("User-Agent"))

                origin.enqueue(MockResponse().setBody("ok"))
                client.newCall(request(origin.url("/same-origin.ts").toString())).execute().use { assertTrue(it.isSuccessful) }
                assertEquals("private=test", origin.takeRequest().getHeader("Cookie"))
            }
        }
    }

    @Test fun secureArchiveRejectsCleartextChildBeforeRequest() {
        MockWebServer().use { server ->
            server.start()
            val client = ArchiveHttp.client("https://example.test/archive.m3u8", emptySet())
            assertThrows(IOException::class.java) {
                client.newCall(request(server.url("/segment.ts").toString())).execute().close()
            }
            assertEquals(0, server.requestCount)
        }
    }
}
