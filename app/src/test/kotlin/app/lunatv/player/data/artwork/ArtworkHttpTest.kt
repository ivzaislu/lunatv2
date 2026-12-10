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

    @Test fun piconFollowsBoundedRedirectWithoutProviderCredentials() = runBlocking {
        MockWebServer().use { origin ->
            MockWebServer().use { cdn ->
                origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.url("/real.png")))
                cdn.enqueue(MockResponse().setHeader("Content-Type", "image/x-png").setBody("sample"))
                val loader = ArtworkHttp()
                assertArrayEquals("sample".toByteArray(),
                    loader.fetch(origin.url("/logo?private=token").toString(), channelLogo = true))
                val request = cdn.takeRequest()
                assertEquals("/real.png", request.path)
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Cookie"))
                assertNull(request.getHeader("Referer"))
            }
        }
    }

    @Test fun piconRedirectLoopAndHtmlRemainRejected() = runBlocking {
        MockWebServer().use { server ->
            val loader = ArtworkHttp()
            server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/logo"))
            assertNull(loader.fetch(server.url("/logo").toString(), channelLogo = true))
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
            assertNull(loader.fetch(server.url("/logo").toString(), channelLogo = true))
            for (hop in 1..4) server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/hop$hop"))
            assertNull(loader.fetch(server.url("/start").toString(), channelLogo = true))
            assertEquals(6, server.requestCount)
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

    @Test fun diagnosticReasonsDistinguishHttpAndRejectedPayload() = runBlocking {
        MockWebServer().use { server ->
            val loader = ArtworkHttp()
            server.enqueue(MockResponse().setResponseCode(404))
            assertEquals(ArtworkFailure.HTTP, loader.fetchResult(server.url("/missing").toString(), true).failure)
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("not an image"))
            assertEquals(ArtworkFailure.REJECTED, loader.fetchResult(server.url("/wrong").toString(), true).failure)
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody("bytes"))
            val result = loader.fetchResult(server.url("/logo").toString(), true)
            assertNull(result.failure)
            assertArrayEquals("bytes".toByteArray(), result.bytes)
        }
    }


    @Test fun diskTtlHonorsNoStoreNoCacheAndAge() = runBlocking {
        MockWebServer().use { server ->
            val loader = ArtworkHttp()
            val url = server.url("/logo.png").toString()
            for ((control, age, expected) in listOf(
                Triple("no-store", "0", 0L),
                Triple("no-cache", "0", 0L),
                Triple("max-age=120", "20", 100_000L),
                Triple("max-age=30", "60", 0L),
                Triple("max-age=604800", "0", ArtworkDiskCache.MAX_TTL)
            )) {
                server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
                    .setHeader("Cache-Control", control).setHeader("Age", age).setBody("sample"))
                val response = loader.fetchResult(url, true)
                assertNotNull(response.bytes)
                assertEquals(expected, response.diskTtlMs)
            }
        }
    }

}
