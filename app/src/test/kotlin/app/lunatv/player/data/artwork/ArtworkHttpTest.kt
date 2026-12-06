package app.lunatv.player.data.artwork

import app.lunatv.core.ArtworkPolicy
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ArtworkHttpTest {
    @Test fun acceptsBoundedRasterResponseWithoutProviderHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody("sample"))
            assertArrayEquals("sample".toByteArray(), ArtworkHttp().fetch(server.url("/logo").toString()))
            val request = server.takeRequest()
            assertNull(request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            assertNull(request.getHeader("Referer"))
        }
    }

    @Test fun rejectsRedirectHtmlAndOversizedChunkedResponse() = runBlocking {
        MockWebServer().use { server ->
            val loader = ArtworkHttp()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
            assertNull(loader.fetch(server.url("/logo").toString()))
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Type", "image/png").setBody("partial"))
            assertNull(loader.fetch(server.url("/logo").toString()))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("not an image"))
            assertNull(loader.fetch(server.url("/logo").toString()))
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
                .setChunkedBody(Buffer().write(ByteArray(ArtworkPolicy.MAX_BYTES + 1)), 8192))
            assertNull(loader.fetch(server.url("/logo").toString()))
        }
    }
}
