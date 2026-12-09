package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class TmdbMetadataRepositoryTest {
    private fun item(kind: MediaKind, ids: ExternalMediaIds?) =
        VodItem(VodKey("private-source", kind, "private-provider-id"), "Private provider title",
            VodMetadata(overview = "Provider description", externalIds = ids))

    private fun response(json: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(json)

    @Test fun connectionAndLookupExposeSafeStatusesAndApiKeyAuthentication() = runBlocking {
        MockWebServer().use { server ->
            val key = "a".repeat(32)
            val api = TmdbMetadataRepository(key, server.url("/3/"))
            server.enqueue(response("""{"images":{"secure_base_url":"https://image.tmdb.org/t/p/"}}"""))
            assertEquals(TmdbStatus.CONNECTED, api.checkConnection())
            val request = server.takeRequest()
            assertEquals("/3/configuration", request.requestUrl!!.encodedPath)
            assertEquals(key, request.requestUrl!!.queryParameter("api_key"))
            assertNull(request.getHeader("Authorization"))
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(TmdbStatus.AUTH_ERROR, api.checkConnection())
            assertEquals(TmdbStatus.NO_ID, api.lookup(item(MediaKind.MOVIE, null), "en-US").status)
            val movie = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(TmdbStatus.AUTH_ERROR, api.lookup(movie, "en-US").status)
            assertEquals(TmdbStatus.AUTH_ERROR, api.lookup(movie, "en-US").status)
            assertEquals(3, server.requestCount)
            server.enqueue(response("""{"images":{"secure_base_url":"https://image.tmdb.org/t/p/"}}"""))
            assertEquals(TmdbStatus.CONNECTED, api.checkConnection())
            server.enqueue(response("""{"id":42,"title":"Correct"}"""))
            assertEquals(TmdbStatus.FOUND, api.lookup(movie, "en-US").status)
            assertTrue(TmdbMetadataRepository.isCompleteCredential(key))
            assertTrue(TmdbMetadataRepository.isCompleteCredential("abc.def.ghi"))
            assertFalse(TmdbMetadataRepository.isCompleteCredential("partial"))
        }
    }

    @Test fun previewDetailsKeepIdentityAndFillMissingFields() {
        val listed = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
            .copy(providerMetadata = VodMetadata(year = 2023, overview = "List", rating = 7.0))
        val detail = listed.copy(providerMetadata = VodMetadata(directors = listOf("Director"), overview = "Detail"))
        val merged = listed.withPreviewDetails(detail)
        assertEquals(listed.key, merged.key)
        assertEquals(2023, merged.year)
        assertEquals(7.0, merged.rating!!, 0.01)
        assertEquals("Detail", merged.overview)
        assertEquals(listOf("Director"), merged.providerMetadata.directors)
        assertEquals(listed, listed.withPreviewDetails(detail.copy(key = detail.key.copy(sourceId = "other"))))
    }

    @Test fun missingDetailIdsUseOnlySameCatalogItem() {
        val detail = item(MediaKind.MOVIE, null)
        val listed = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
        assertEquals(42L, detail.withCatalogIds(listed).providerMetadata.externalIds?.tmdbId)
        assertNull(detail.withCatalogIds(listed.copy(key = listed.key.copy(sourceId = "other"))).providerMetadata.externalIds)
        assertEquals(42L, listed.withCatalogIds(detail).providerMetadata.externalIds?.tmdbId)
    }

    @Test fun titleYearFallbackRejectsAmbiguousAndIncompleteResults() = runBlocking {
        MockWebServer().use { server ->
            val api = TmdbMetadataRepository("test-token", server.url("/3/"))
            val movie = item(MediaKind.MOVIE, null).copy(providerTitle = "RU: Example (2023) [4K]")
            server.enqueue(response("""{"total_pages":1,"total_results":1,"results":[{"id":42,"title":"Example","release_date":"2023-01-01"}]}"""))
            server.enqueue(response("""{"id":42,"title":"Пример","original_title":"Example","release_date":"2023-01-01"}"""))
            assertEquals("Пример", api.find(movie, "ru-RU")?.title)
            val search = server.takeRequest().requestUrl!!
            assertEquals("/3/search/movie", search.encodedPath)
            assertEquals("Example", search.queryParameter("query"))
            assertEquals("2023", search.queryParameter("primary_release_year"))
            assertEquals("false", search.queryParameter("include_adult"))
            assertFalse(search.toString().contains("private-source"))
            assertEquals("/3/movie/42", server.takeRequest().requestUrl!!.encodedPath)
            assertEquals("Пример", api.find(movie, "ru-RU")?.title)
            val series = item(MediaKind.SERIES, null).copy(providerTitle = "Show (2020)")
            server.enqueue(response("""{"total_pages":1,"total_results":2,"results":[{"id":1,"name":"Show","first_air_date":"2020-01-01"},{"id":2,"name":"Show","first_air_date":"2020-02-01"}]}"""))
            assertEquals(TmdbStatus.NO_MATCH, api.lookup(series, "en-US").status)
            val tv = server.takeRequest().requestUrl!!
            assertEquals("/3/search/tv", tv.encodedPath)
            assertEquals("2020", tv.queryParameter("first_air_date_year"))
            assertEquals(TmdbStatus.NO_ID, api.lookup(movie.copy(providerTitle = "Example"), "ru-RU").status)
            assertEquals(TmdbStatus.NO_ID, api.lookup(movie.copy(providerTitle = "https://private.test (2023)"), "ru-RU").status)
            assertEquals(TmdbStatus.NO_ID, api.lookup(movie.copy(providerMetadata = VodMetadata(year = 2022)), "ru-RU").status)
            server.enqueue(response("""{"total_pages":2,"total_results":21,"results":[{"id":42,"title":"Example","release_date":"2023-01-01"}]}"""))
            assertEquals(TmdbStatus.NO_MATCH, api.lookup(movie, "de-DE").status)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun positiveAndNegativeMetadataCacheExpireAfterTenMinutes() = runBlocking {
        MockWebServer().use { server ->
            var now = 0L
            val api = TmdbMetadataRepository("test-token", server.url("/3/")) { now }
            val movie = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
            val missing = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 43))
            server.enqueue(response("""{"id":42,"title":"First"}"""))
            server.enqueue(MockResponse().setResponseCode(404))
            assertEquals("First", api.find(movie, "en-US")?.title)
            assertNull(api.find(missing, "en-US"))
            now = 599_999L
            assertEquals("First", api.find(movie, "en-US")?.title)
            assertNull(api.find(missing, "en-US"))
            assertEquals(2, server.requestCount)
            now = 600_000L
            server.enqueue(response("""{"id":42,"title":"Updated"}"""))
            server.enqueue(response("""{"id":43,"title":"Available"}"""))
            assertEquals("Updated", api.find(movie, "en-US")?.title)
            assertEquals("Available", api.find(missing, "en-US")?.title)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun exactMovieIdLocalizesMetadataAndCachesWithoutSendingProviderData() = runBlocking {
        MockWebServer().use { server ->
            val api = TmdbMetadataRepository("test-token", server.url("/3/"))
            val movie = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
            server.enqueue(response("""{"id":42,"title":"Film DE","original_title":"Original","overview":"Beschreibung","release_date":"2024-01-02","runtime":100,"poster_path":"/poster.jpg","backdrop_path":"/background.jpg","vote_count":100,"vote_average":7.5,"genres":[{"name":"Drama"}],"credits":{"cast":[{"name":"Actor"}],"crew":[{"job":"Producer","name":"Producer"},{"job":"Director","name":"Director A"},{"job":"Director","name":"Director A"},{"job":"Director","name":"Director B"}]},"videos":{"results":[{"site":"Vimeo","type":"Trailer","key":"abcdefghijk"},{"site":"YouTube","type":"Teaser","key":"abcdefghijk"},{"site":"YouTube","type":"Trailer","key":"bad/url"},{"site":"YouTube","type":"Trailer","key":"abcdefghijk","official":false},{"site":"YouTube","type":"Trailer","key":"ABCDEFGHIJK","official":true}]}}"""))
            val metadata = api.find(movie, "de-DE")!!
            assertEquals("Film DE", metadata.title)
            assertEquals("Original", metadata.originalTitle)
            assertEquals("Beschreibung", metadata.overview)
            assertEquals(2024, metadata.year)
            assertEquals(100, metadata.runtimeMinutes)
            assertEquals("https://image.tmdb.org/t/p/w500/poster.jpg", metadata.poster)
            assertEquals("https://image.tmdb.org/t/p/w780/background.jpg", metadata.backdrop)
            assertEquals(listOf("Drama"), metadata.genres)
            assertEquals(listOf("Actor"), metadata.cast)
            assertEquals(listOf("Director A", "Director B"), metadata.directors)
            assertEquals("ABCDEFGHIJK", metadata.trailerYoutubeId)
            assertEquals(7.5, metadata.rating!!, 0.001)
            val request = server.takeRequest()
            assertEquals("/3/movie/42", request.requestUrl!!.encodedPath)
            assertEquals("de-DE", request.requestUrl!!.queryParameter("language"))
            assertEquals("credits,videos", request.requestUrl!!.queryParameter("append_to_response"))
            assertEquals("Bearer test-token", request.getHeader("Authorization"))
            assertFalse(request.path!!.contains("private"))
            assertFalse(request.path!!.contains("test-token"))
            assertEquals(metadata, api.find(movie, "de-DE"))
            assertEquals(1, server.requestCount)
            server.enqueue(response("""{"id":42,"title":"Film EN"}"""))
            assertEquals("Film EN", api.find(movie, "en-US")!!.title)
            assertEquals(2, server.requestCount)
            assertEquals(movie.key, movie.copy(enrichment = metadata).key)
            assertFalse(api.toString().contains("test-token"))
        }
    }

    @Test fun onlyTypedExactIdsCanMatchAndImdbAmbiguityIsNotGuessed() = runBlocking {
        MockWebServer().use { server ->
            val api = TmdbMetadataRepository("test-token", server.url("/3/"))
            assertNull(api.find(item(MediaKind.MOVIE, null), "en-US"))
            assertNull(api.find(item(MediaKind.SERIES, ExternalMediaIds(MetadataKind.MOVIE, 42)), "en-US"))
            assertNull(api.find(item(MediaKind.EPISODE, ExternalMediaIds(MetadataKind.TV, 42)), "en-US"))
            assertEquals(0, server.requestCount)
            val tv = item(MediaKind.SERIES, ExternalMediaIds(MetadataKind.TV, imdbId = "tt1234567"))
            server.enqueue(response("""{"movie_results":[{"id":99}],"tv_results":[{"id":7}]}"""))
            server.enqueue(response("""{"id":7,"name":"Show","first_air_date":"2020-01-01","poster_path":"https://other.test/x.jpg","backdrop_path":"/../x.jpg","vote_count":0,"vote_average":9.0}"""))
            val result = api.find(tv, "ru-RU")!!
            assertEquals("Show", result.title)
            assertEquals(2020, result.year)
            assertNull(result.poster)
            assertNull(result.backdrop)
            assertNull(result.rating)
            val find = server.takeRequest().requestUrl!!
            assertEquals("/3/find/tt1234567", find.encodedPath)
            assertEquals("imdb_id", find.queryParameter("external_source"))
            assertEquals("/3/tv/7", server.takeRequest().requestUrl!!.encodedPath)
            server.enqueue(response("""{"tv_results":[{"id":1},{"id":2}]}"""))
            val ambiguous = item(MediaKind.SERIES, ExternalMediaIds(MetadataKind.TV, imdbId = "tt7654321"))
            assertNull(api.find(ambiguous, "ru-RU"))
            assertNull(api.find(ambiguous, "ru-RU"))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun failuresBackOffWithoutHidingProviderAndRedirectsNeverCarryToken() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                var now = 0L
                val api = TmdbMetadataRepository("test-token", server.url("/3/")) { now }
                val movie = item(MediaKind.MOVIE, ExternalMediaIds(MetadataKind.MOVIE, 42))
                server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other.url("/capture")))
                assertNull(api.find(movie, "en-US"))
                assertEquals(0, other.requestCount)
                assertNull(api.find(movie, "en-US"))
                assertEquals(1, server.requestCount)
                now += 30_001L
                server.enqueue(MockResponse().setResponseCode(429))
                assertNull(api.find(movie, "en-US"))
                now += 119_999L
                assertNull(api.find(movie, "en-US"))
                assertEquals(2, server.requestCount)
                now += 2L
                server.enqueue(response("""{"id":99,"title":"Wrong film"}"""))
                assertNull(api.find(movie, "en-US"))
                assertEquals("Private provider title", movie.title)
                now += 30_001L
                server.enqueue(response(" ".repeat(1_048_577)))
                assertNull(api.find(movie, "en-US"))
                now += 30_001L
                server.enqueue(response("""{"id":42,"title":"Correct"}"""))
                assertEquals("Correct", api.find(movie, "en-US")!!.title)
            }
        }
    }
}
