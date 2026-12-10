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

    @Test fun singleStreamWithDifferentTitleIsMovieUnlessThereIsEpisodeEvidence() {
        fun classify(raw: String, title: String = "Film", request: JsonObject? = null) =
            VPortalKinds.detailKind(json(raw), title, request)
        val single = """{"type":"multistream","items":[{"type":"stream","title":"1080p"}]}"""
        assertEquals(MediaKind.MOVIE, classify(single))
        assertEquals(MediaKind.SERIES, classify(single, "Show. Сезон 1."))
        assertEquals(MediaKind.SERIES, classify(single, request = json("""{"cmd":"flick","fid":1,"season":1}""")))
        assertEquals(MediaKind.SERIES, classify("""{"type":"multistream","items":[{"type":"stream","title":"Special","episode_number":1}]}"""))
        assertEquals(MediaKind.SERIES, classify("""{"type":"multistream","items":[{"type":"stream","title":"Show — серия 1"}]}"""))
        assertEquals(MediaKind.SERIES, classify("""{"type":"multistream","items":[{"type":"stream","title":"Episode 1"}]}""", "Episode 1"))
        assertNull(classify("""{"type":"multistream","count":2,"items":[{"type":"stream","title":"1080p"}]}"""))
        assertNull(classify("""{"type":"multistream","has_more":true,"items":[{"type":"stream","title":"1080p"}]}"""))
        assertNull(classify("""{"type":"multistream","truncated":true,"items":[{"type":"stream","title":"1080p"}]}"""))
        assertNull(classify("""{"type":"multistream","items":[{"type":"stream","title":"1080p"},{"type":"next","request":{"offset":1}}]}"""))
    }

    @Test fun moviePlaybackRejectsSingleEpisodeAndIncompleteContainer() = runBlocking {
        MockWebServer().use { server ->
            val portal = api(server)
            val locator = portal.movieLocator(json("""{"type":"multistream","title":"Film","request":{"cmd":"flick","fid":1}}"""), JsonObject(), "films")
            server.enqueue(response("""{"type":"multistream","items":[{"type":"stream","title":"Episode 1","url":"https://stream.test/wrong"}]}"""))
            fails(ProviderFailure.UNSUPPORTED) { portal.resolve(locator) }
            server.enqueue(response("""{"type":"multistream","count":2,"items":[{"type":"stream","title":"1080p","url":"https://stream.test/wrong"}]}"""))
            fails(ProviderFailure.UNSUPPORTED) { portal.resolve(locator) }
            server.enqueue(response("""{"type":"multistream","items":[{"type":"stream","title":"Release HD","request":{"cmd":"flick","fid":2}}]}"""))
            server.enqueue(response("""{"type":"stream","url":"https://stream.test/fresh"}"""))
            assertEquals("https://stream.test/fresh", portal.resolve(locator).url)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun categorySummaryReadsOnlyRootAndSamplesAndDoesNotInventKindTotals() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","items":[{"type":"category","title":"Films","request":{"cmd":"films"}},{"type":"category","title":"Shows","request":{"cmd":"shows"}}]}"""))
            server.enqueue(response("""{"type":"category","count":13196,"items":[{"type":"stream","title":"Private film","url":"https://stream.test/temporary"},{"type":"next","request":{"offset":1}}]}"""))
            server.enqueue(response("""{"type":"category","count":4928,"items":[{"type":"multistream","title":"Private show","request":{"cmd":"show"}},{"type":"next","request":{"offset":1}}]}"""))
            val result = requireNotNull(api(server).categorySummaries())
            assertEquals(18124L, result.movies.endpointCounts["vportal_memberships"])
            assertNull(result.movies.endpointCounts["vod"])
            assertNull(result.series.endpointCounts["series"])
            assertEquals(listOf(13196L), result.movies.categories.map { it.reportedCount })
            assertEquals(listOf(4928L), result.series.categories.map { it.reportedCount })
            assertEquals(listOf("Films"), result.movies.categories.map { it.title })
            assertEquals(listOf("Shows"), result.series.categories.map { it.title })
            assertEquals(VPORTAL_CATEGORY_CLASSIFICATION_VERSION, result.movies.endpointCounts[VPORTAL_CATEGORY_CLASSIFICATION_KEY])
            assertFalse(result.toString().contains("Private film"))
            assertFalse(result.toString().contains("temporary"))
            assertEquals(3, server.requestCount)
            assertEquals(100, json(server.takeRequest().body.readUtf8()).get("limit").asInt)
            repeat(2) { assertEquals(10, json(server.takeRequest().body.readUtf8()).get("limit").asInt) }
        }
    }

    @Test fun unknownCountAndExplicitCompleteKindsAreConservative() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","movies_count":1,"items":[{"type":"category","title":"Films","request":{"cmd":"films"}},{"type":"category","title":"Unknown","request":{"cmd":"unknown"}}]}"""))
            server.enqueue(response("""{"type":"category","count":1,"items":[{"type":"stream","title":"Film","url":"https://stream.test/movie"}]}"""))
            server.enqueue(response("""{"type":"category","items":[{"type":"multistream","title":"Show","request":{"cmd":"show"}}]}"""))
            val result = requireNotNull(api(server).categorySummaries())
            assertEquals(1L, result.movies.endpointCounts["vod"])
            assertNull(result.movies.endpointCounts["vportal_memberships"])
            assertEquals(listOf("Films"), result.movies.categories.map { it.title })
            assertEquals(listOf("Unknown"), result.series.categories.map { it.title })
            assertNull(result.series.categories.single().reportedCount)
        }
    }

    @Test fun observedRussianCategoriesDistinguishFilmContainersAndNumberedSeasons() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","items":[
                {"type":"category","title":"фильмы","request":{"cmd":"flicks","fid":1}},
                {"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}},
                {"type":"category","title":"мультфильмы","request":{"cmd":"flicks","fid":3}}]}"""))
            server.enqueue(response("""{"type":"category","count":100,"items":[{"type":"multistream","title":"Короткий фильм","request":{"cmd":"flick","fid":10}},{"type":"next","request":{"offset":1}}]}"""))
            server.enqueue(response("""{"type":"category","count":200,"items":[{"type":"multistream","title":"Зависть","request":{"cmd":"flick","fid":20}},{"type":"next","request":{"offset":1}}]}"""))
            server.enqueue(response("""{"type":"category","count":300,"items":[{"type":"multistream","title":"Мультфильм","request":{"cmd":"flick","fid":30}},{"type":"multistream","title":"Шоу. Сезон 2.","request":{"cmd":"flick","fid":31}},{"type":"next","request":{"offset":2}}]}"""))
            val result = requireNotNull(api(server).categorySummaries())
            assertEquals(listOf("фильмы","мультфильмы"), result.movies.categories.map { it.title })
            assertEquals(listOf("сериалы","мультфильмы"), result.series.categories.map { it.title })
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun mixedAndNestedCategoriesRemainInBothAndKnownEmptyIsExcluded() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","items":[
                {"type":"category","title":"Mixed","request":{"cmd":"mixed"}},
                {"type":"category","title":"Nested","request":{"cmd":"nested"}},
                {"type":"category","title":"Empty","request":{"cmd":"empty"}}]}"""))
            server.enqueue(response("""{"type":"category","count":20,"items":[
                {"type":"stream","title":"Film","request":{"cmd":"play","id":"f"}},
                {"type":"multistream","title":"Show","request":{"cmd":"show","id":"s"}},
                {"type":"next","request":{"offset":2}}]}"""))
            server.enqueue(response("""{"type":"category","items":[{"type":"category","title":"Child","request":{"cmd":"child"}}]}"""))
            server.enqueue(response("""{"type":"category","count":0,"items":[]}"""))
            val result = requireNotNull(api(server).categorySummaries())
            assertEquals(listOf("Mixed", "Nested"), result.movies.categories.map { it.title })
            assertEquals(result.movies.categories, result.series.categories)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun incompleteRootOrFailedSampleDoesNotPublishSummary() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"type":"videoportal","items":[{"type":"next","request":{"offset":1}}]}"""))
            assertNull(api(server).categorySummaries())
            assertEquals(1, server.requestCount)
            server.enqueue(response("""{"type":"videoportal","items":[{"type":"category","title":"Films","request":{"cmd":"films"}}]}"""))
            server.enqueue(MockResponse().setResponseCode(404))
            assertNull(api(server).categorySummaries())
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun playbackResolutionLeavesRetryBudgetToSessionAndHonorsServerDeferral() = runBlocking {
        MockWebServer().use { server ->
            val portal = api(server)
            val locator = portal.movieLocator(json("""{"type":"stream","request":{"cmd":"play","id":"42"}}"""), JsonObject(), "films")
            server.enqueue(MockResponse().setResponseCode(503))
            fails(ProviderFailure.NETWORK) { portal.resolve(locator) }
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setResponseCode(429))
            try { portal.resolve(locator); fail("Expected rate limit") }
            catch (e: ProviderException) {
                assertEquals(ProviderFailure.RATE_LIMIT, e.reason)
                assertFalse(e.allowAutomaticRetry)
            }
            server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "120"))
            try { portal.resolve(locator); fail("Expected deferred retry") }
            catch (e: ProviderException) {
                assertEquals(ProviderFailure.NETWORK, e.reason)
                assertFalse(e.allowAutomaticRetry)
            }
            server.enqueue(response("""{"type":"stream","url":"https://stream.test/fresh"}"""))
            assertTrue(portal.resolve(locator).refreshableLink)
            assertEquals(4, server.requestCount)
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
