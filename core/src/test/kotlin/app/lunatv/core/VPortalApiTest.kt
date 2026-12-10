package app.lunatv.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class VPortalApiTest {
    private fun api(server: MockWebServer) = VPortalApi(Connection(server.url("/cabinet/").toString(), portalKey = "private-key"))
    private fun json(raw: String) = JsonParser.parseString(raw).asJsonObject
    private fun response(raw: String) = MockResponse().setBody(raw)
    private suspend fun fails(reason: ProviderFailure, block: suspend () -> Unit) {
        try { block(); fail("Expected provider failure") }
        catch (e: ProviderException) { assertEquals(reason, e.reason) }
    }

    @Test fun rootAccessOnlyUsesOriginalProtocolAndNoCatalogueTraversal() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","items":[{"type":"category","title":"Films","request":{"cmd":"category","id":"1"}}]}"""))
            val portal = api(server)
            portal.validateAccess()
            val req = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("POST", req.method)
            assertEquals("/cabinet/", req.path)
            assertEquals("LunaTV", req.getHeader("User-Agent"))
            assertEquals(json("""{"app":"LunaTV","key":"private-key"}"""), json(req.body.readUtf8()))
            assertEquals(1, server.requestCount)
            assertFalse(portal.toString().contains("private-key"))
        }
    }

    @Test fun rejectsRefusalRedirectRateLimitAndIncompleteWithoutRetry() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"))
            server.enqueue(MockResponse().setResponseCode(429))
            server.enqueue(response("""{"type":"videoportal","items":[],"truncated":true}"""))
            val portal = api(server)
            fails(ProviderFailure.AUTHENTICATION) { portal.validateAccess() }
            fails(ProviderFailure.UNSUPPORTED) { portal.validateAccess() }
            fails(ProviderFailure.RATE_LIMIT) { portal.validateAccess() }
            fails(ProviderFailure.INCOMPLETE) { portal.validateAccess() }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun searchIsOneRequestAndRejectsCredentialFieldsInRoutes() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"category","items":[]}"""))
            val portal = api(server)
            portal.search("Film")
            val body = json(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8())
            assertEquals("search", body.get("cmd").asString)
            assertEquals("Film", body.get("query").asString)
            fails(ProviderFailure.INVALID_RESPONSE) { portal.catalogue(json("""{"nested":{"key":"other"}}""")) }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun directMovieResolvesAgainWithoutPersistingExpiredUrlOrSendingKeyToStreamHost() = runBlocking {
        MockWebServer().use { server ->
            val portal = api(server)
            val row = json("""{"type":"stream","id":"42","title":"Film","url":"https://stream.test/expired"}""")
            val locator = portal.movieLocator(row, json("""{"cmd":"category","id":"1"}"""), "films")
            assertFalse(locator.opaque.contains("expired"))
            assertFalse(locator.opaque.contains("private-key"))
            server.enqueue(response("""{"type":"category","items":[{"type":"stream","id":"42","title":"Film","url":"https://stream.test/fresh"}]}"""))
            val stream = portal.resolve(locator)
            assertEquals("https://stream.test/fresh", stream.url)
            assertTrue(stream.headers.isEmpty())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun requestLocatorResolvesHighestVariantAndRejectsEmbeddedCredentials() = runBlocking {
        MockWebServer().use { server ->
            val portal = api(server)
            val locator = portal.movieLocator(json("""{"type":"stream","request":{"cmd":"play","id":"42"}}"""), JsonObject(), "films")
            server.enqueue(response("""{"type":"stream","variants":{"720":"https://stream.test/small","1080":"https://stream.test/big","2160":"https://user:pass@stream.test/bad"}}"""))
            assertEquals("https://stream.test/big", portal.resolve(locator).url)
        }
    }

    @Test fun cancellationInterruptsOutstandingHttpCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch(Dispatchers.IO) { api(server).validateAccess() }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        }
    }
}
