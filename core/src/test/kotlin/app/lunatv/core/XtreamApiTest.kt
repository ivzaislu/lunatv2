package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    @Test fun liveChannelsReadMetadataWithoutTrustingProviderPlaybackUrls() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":42,"name":"News HD","category_id":"9","num":5,"epg_channel_id":"news.example","stream_icon":"https://logos.test/news.png","tv_archive":1,"tv_archive_duration":"7","direct_source":"https://other.test/private"},{"stream_id":"43","name":"Local","tv_archive":0,"tv_archive_duration":7}]"""))
            val channels = api.liveChannels()
            assertEquals(2, channels.size)
            val first = channels.first()
            assertEquals("42", first.id)
            assertEquals("News HD", first.title)
            assertEquals("9", first.categoryId)
            assertEquals("5", first.number)
            assertEquals("news.example", first.epgId)
            assertEquals("https://logos.test/news.png", first.logo)
            assertEquals(7, first.archiveDays)
            assertNull(channels.last().archiveDays)
            assertEquals("get_live_streams", server.takeRequest().requestUrl!!.queryParameter("action"))
            val stream = api.liveStream(first.id, "m3u8")
            val url = stream.url.toHttpUrlOrNull()!!
            assertEquals(listOf("panel", "live", "user&name", "p+?ss", "42.m3u8"), url.pathSegments)
            assertEquals(server.url("/").host, url.host)
            assertEquals("Test UA", stream.headers["User-Agent"])
            assertFalse(stream.toString().contains("p+?ss"))
            assertEquals("ts", api.liveExtension(XtreamApi.Access(setOf("ts", "m3u8"))))
            assertEquals("m3u8", api.liveExtension(XtreamApi.Access(setOf("m3u8"))))
        }
    }

    @Test fun liveIconsResolveRelativeAddressesWithoutProviderCredentials() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":1,"name":"A","stream_icon":" /icons/a.png "},{"stream_id":2,"name":"B","stream_icon":"icons/b.png"},{"stream_id":3,"name":"C","stream_icon":"https://logos.test/a.png?username=private"},{"stream_id":4,"name":"D","stream_icon":"null"}]"""))
            val channels = api.liveChannels()
            assertEquals(server.url("/icons/a.png").toString(), channels[0].logo)
            assertEquals(server.url("/panel/icons/b.png").toString(), channels[1].logo)
            assertNull(channels[2].logo)
            assertNull(channels[3].logo)
        }
    }

    @Test fun malformedOrDuplicateLiveEntriesNeverProducePartialSuccess() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            for (json in listOf(
                """[{"stream_id":42,"name":"Valid"},{"stream_id":42,"name":"Duplicate"}]""",
                """[{"stream_id":42,"name":"Valid"},{"stream_id":"bad","name":"Invalid"}]""",
                """{"user_info":{"auth":0}}""")) {
                server.enqueue(body(json))
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.liveChannels() })
            }
        }
    }

    @Test fun xmltvAndArchiveUseConfiguredPrefixAndEncodedCredentials() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            val xmltv = api.xmltvUrl().toHttpUrlOrNull()!!
            assertEquals("/panel/xmltv.php", xmltv.encodedPath)
            assertEquals("user&name", xmltv.queryParameter("username"))
            assertEquals("p+?ss", xmltv.queryParameter("password"))
            val now = 1_800_000_000_000L
            val start = now - 7_200_000L
            val end = now - 3_600_000L
            val archive = api.archiveStream("xtream:42:ts", 7, start, end, now, 0, 60_000L)
            val url = archive.stream.url.toHttpUrlOrNull()!!
            assertEquals(listOf("panel", "timeshift", "user&name", "p+?ss", "59"), url.pathSegments.take(5))
            assertEquals("42.ts", url.pathSegments.last())
            assertEquals(60_000L, archive.serverSeekStepMs)
            assertTrue(archive.serverSeek)
            assertEquals(CatchupResult.Unavailable(CatchupUnavailable.NO_METADATA),
                XtreamApi.archiveCheck("xtream:42:ts", null, start, end, now, 0))
            assertEquals(CatchupResult.Unavailable(CatchupUnavailable.INVALID_TIME),
                XtreamApi.archiveCheck("xtream:42:ts", 7, start + 1000, end, now, 0))
            assertEquals(CatchupResult.Unavailable(CatchupUnavailable.OUTSIDE_WINDOW),
                XtreamApi.archiveCheck("xtream:42:ts", 1, start, end, now + 86_400_000L, 0))
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun moviesUseProviderMetadataAndResolveOnlyVerifiedMovieId() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":42,"name":"A Film","category_id":"9","stream_icon":"https://logos.test/a.jpg","rating":"7.2","year":"2024","container_extension":"mkv","direct_source":"https://other.test/secret"}]"""))
            val movie = api.movies().single()
            assertEquals("42", movie.id)
            assertEquals("9", movie.category)
            assertEquals(2024, movie.metadata.year)
            assertEquals(7.2, movie.metadata.rating!!, 0.001)
            assertEquals("https://logos.test/a.jpg", movie.metadata.poster)
            assertEquals("get_vod_streams", server.takeRequest().requestUrl!!.queryParameter("action"))
            server.enqueue(body("""{"info":{"plot":"Description","genre":"Drama, Action","duration_secs":5400,"backdrop_path":["https://logos.test/back.jpg"]},"movie_data":{"stream_id":42,"name":"A Film","container_extension":"mkv","direct_source":"https://other.test/secret"}}"""))
            val details = api.movieInfo("42")
            val request = server.takeRequest().requestUrl!!
            assertEquals("get_vod_info", request.queryParameter("action"))
            assertEquals("42", request.queryParameter("vod_id"))
            assertEquals("Description", details.metadata.overview)
            assertEquals(listOf("Drama", "Action"), details.metadata.genres)
            assertEquals(90, details.metadata.runtimeMinutes)
            assertEquals("https://logos.test/back.jpg", details.metadata.backdrop)
            val url = api.movieStream(details).url.toHttpUrlOrNull()!!
            assertEquals(listOf("panel", "movie", "user&name", "p+?ss", "42.mkv"), url.pathSegments)
            assertEquals(server.url("/").host, url.host)
            server.enqueue(body("""{"movie_data":{"stream_id":43,"name":"Different","container_extension":"mp4"}}"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.movieInfo("42") })
            server.enqueue(body("""{"movie_data":{"stream_id":42,"name":"A Film","container_extension":"../x"}}"""))
            assertEquals(ProviderFailure.UNSUPPORTED, failure { api.movieStream(api.movieInfo("42")) })
        }
    }

    @Test fun duplicateOrInvalidMoviesAreNotAcceptedAsPartialCatalog() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":1,"name":"First"},{"stream_id":1,"name":"Duplicate"}]"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.movies() })
            server.enqueue(body("""[{"stream_id":1,"name":"First"},{"stream_id":"invalid","name":"Broken"}]"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.movies() })
        }
    }

    @Test fun seriesAndEpisodesUseProviderIdsAndIgnoreDirectSource() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"series_id":"12","name":"Show","category_id":"9","cover":"https://logos.test/cover.jpg","releaseDate":"2024-01-01","rating":"8.0"}]"""))
            val series = api.series().single()
            assertEquals("12", series.id)
            assertEquals(2024, series.metadata.year)
            assertEquals("9", series.category)
            assertEquals("get_series", server.takeRequest().requestUrl!!.queryParameter("action"))
            server.enqueue(body("""{"info":{"name":"Show","plot":"Story"},"seasons":[{"season_number":9}],"episodes":{"2":[{"id":"43","episode_num":2,"title":"Second","season":2,"container_extension":"mkv","direct_source":"https://other.test/private"},{"id":"42","episode_num":"1","title":"First","season":2,"container_extension":"mp4","info":{"plot":"Episode story"}}]}}"""))
            val detail = api.seriesInfo("12")
            val request = server.takeRequest().requestUrl!!
            assertEquals("get_series_info", request.queryParameter("action"))
            assertEquals("12", request.queryParameter("series_id"))
            assertEquals(listOf("42","43"), detail.episodes.map { it.id })
            val first = detail.episodes.first()
            assertEquals(VodKey("source", MediaKind.EPISODE, "12:42"), first.item("source").key)
            assertEquals("Episode story", first.metadata.overview)
            assertEquals(listOf("panel","series","user&name","p+?ss","42.mp4"),
                api.episodeStream(first).url.toHttpUrlOrNull()!!.pathSegments)
            assertFalse(first.toString().contains("private"))
        }
    }

    @Test fun seriesRejectsWrongSeasonDuplicateEpisodesAndWrongParent() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            for (json in listOf(
                """{"info":{"series_id":13,"name":"Wrong"},"episodes":{}}""",
                """{"info":{"name":"Show"},"episodes":{"1":[{"id":"42","episode_num":1,"title":"One","season":2}]}}""",
                """{"info":{"name":"Show"},"episodes":{"1":[{"id":"42","episode_num":1,"title":"One"},{"id":"42","episode_num":2,"title":"Duplicate"}]}}""",
                """{"info":{"name":"Show"}}""")) {
                server.enqueue(body(json))
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.seriesInfo("12") })
            }
            server.enqueue(body("""{"info":{"name":"Show"},"episodes":[[],[{"id":"42","episode_num":1,"title":"One","season":1,"info":[]}]]}"""))
            assertEquals(1, api.seriesInfo("12").episodes.single().season)
        }
    }

    @Test fun providerExternalIdsRemainTypedAndNeverReplacePlaybackIdentity() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":42,"name":"Movie","tmdb":"123","imdb_id":"tt1234567"},{"stream_id":43,"name":"No match","tmdb":"0","imdb_id":"bad"}]"""))
            val rows = api.movies()
            assertEquals(ExternalMediaIds(MetadataKind.MOVIE, 123, "tt1234567"), rows.first().metadata.externalIds)
            assertEquals("42", rows.first().id)
            assertNull(rows.last().metadata.externalIds)
            server.enqueue(body("""{"info":{"tmdb_id":321,"imdb_id":"tt7654321"},"movie_data":{"stream_id":42,"name":"Movie","container_extension":"mp4"}}"""))
            val movie = api.movieInfo("42")
            assertEquals(ExternalMediaIds(MetadataKind.MOVIE, 321, "tt7654321"), movie.metadata.externalIds)
            assertTrue(api.movieStream(movie).url.endsWith("/42.mp4"))
            server.enqueue(body("""[{"series_id":12,"name":"Show","tmdb":456}]"""))
            assertEquals(ExternalMediaIds(MetadataKind.TV, 456), api.series().single().metadata.externalIds)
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
    @Test fun vodCategoryRequestsAreScopedAndRejectIgnoredCategoryFilters() = runBlocking {
        MockWebServer().use { server ->
            val api = client(server)
            server.enqueue(body("""[{"stream_id":1,"name":"A","category_id":"9"}]"""))
            assertEquals("1", api.movies("9").single().id)
            val movieRequest = server.takeRequest().requestUrl!!
            assertEquals("get_vod_streams", movieRequest.queryParameter("action"))
            assertEquals("9", movieRequest.queryParameter("category_id"))
            server.enqueue(body("""[{"series_id":"2","name":"Show","category_id":"8"}]"""))
            assertEquals("2", api.series("8").single().id)
            val seriesRequest = server.takeRequest().requestUrl!!
            assertEquals("get_series", seriesRequest.queryParameter("action"))
            assertEquals("8", seriesRequest.queryParameter("category_id"))
            server.enqueue(body("""[{"stream_id":3,"name":"Wrong","category_id":"7"}]"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.movies("9") })
            server.enqueue(body("""[{"series_id":"4","name":"Wrong","category_id":"7"}]"""))
            assertEquals(ProviderFailure.INVALID_RESPONSE, failure { api.series("8") })
            assertEquals(4, server.requestCount)
        }
    }

}
