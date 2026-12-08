package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class XtreamApiTest {
    private fun client(server: MockWebServer) = XtreamApi(Connection(
        server.url("/panel/").toString(), "user&name", "p+?ss", userAgent = "Test UA"))
    private fun body(json: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(json)
    private suspend fun failure(block: suspend () -> Unit): ProviderFailure {
        try { block(); fail("Expected provider failure") } catch (e: ProviderException) {
            assertFalse(e.toString().contains("p+?ss"))
            return e.reason
        }
        error("Unreachable")
    }

    @Test fun loginUsesEncodedCredentialsAndOnlyRecognizedFormats() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(body("""{"user_info":{"auth":"1","status":"Active","password":"private","allowed_output_formats":["ts","m3u8","rtmp"]},"server_info":{"url":"other.test"}}"""))
            val api = client(server)
            assertEquals(setOf("ts", "m3u8"), api.validateAccess().allowedFormats)
            val request = server.takeRequest()
            assertEquals("/panel/player_api.php", request.requestUrl!!.encodedPath)
            assertEquals("user&name", request.requestUrl!!.queryParameter("username"))
            assertEquals("p+?ss", request.requestUrl!!.queryParameter("password"))
            assertNull(request.requestUrl!!.queryParameter("action"))
            assertEquals("Test UA", request.getHeader("User-Agent"))
            assertFalse(api.toString().contains("p+?ss"))
        }
    }

    @Test fun allCategoryKindsUseTheirOwnActionAndRejectPartialResponses() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            for ((kind, action) in listOf(MediaKind.LIVE to "get_live_categories",
                MediaKind.MOVIE to "get_vod_categories", MediaKind.SERIES to "get_series_categories")) {
                server.enqueue(body("""[{"category_id":"12","category_name":"News","parent_id":0},{"category_id":13,"category_name":"Local","parent_id":"12"}]"""))
                assertEquals(listOf(Category("12", "News"), Category("13", "Local", "12")), api.categories(kind))
                assertEquals(action, server.takeRequest().requestUrl!!.queryParameter("action"))
            }
            server.enqueue(body("[]"))
            assertTrue(api.categories(MediaKind.LIVE).isEmpty())
            server.enqueue(body("""[{"category_id":"1","category_name":"OK"},{"category_id":"bad","category_name":"Broken"}]"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.categories(MediaKind.LIVE) })
            assertEquals(ProviderFailure.UNSUPPORTED, failure { api.categories(MediaKind.EPISODE) })
        }
    }

    @Test fun authenticationAndTransportErrorsAreSafe() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            for (json in listOf("""{"user_info":{"auth":0}}""", """{"user_info":{"auth":1,"status":"Expired"}}""")) {
                server.enqueue(body(json))
                assertEquals(ProviderFailure.AUTHENTICATION, failure { api.validateAccess() })
            }
            for ((code, expected) in listOf(401 to ProviderFailure.AUTHENTICATION,
                403 to ProviderFailure.AUTHENTICATION, 429 to ProviderFailure.RATE_LIMIT, 503 to ProviderFailure.NETWORK,
                206 to ProviderFailure.INVALID_RESPONSE)) {
                server.enqueue(MockResponse().setResponseCode(code))
                assertEquals(expected, failure { api.validateAccess() })
            }
            server.enqueue(body("""{"user_info":{"status":"Active"}}"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.validateAccess() })
            server.enqueue(body("{} {}"))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.validateAccess() })
        }
    }

    @Test fun redirectsAndOversizedResponsesNeverForwardCredentialsOrBecomeValid() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                other.start()
                val api = client(server)
                server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other.url("/player_api.php")))
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.validateAccess() })
                assertEquals(0, other.requestCount)
                server.enqueue(body(" ".repeat(2 * 1024 * 1024 + 1)))
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.validateAccess() })
            }
        }
    }
}
