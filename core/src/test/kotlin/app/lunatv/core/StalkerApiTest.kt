package app.lunatv.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StalkerApiTest {
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun handshake() = json("""{"js":{"token":"portal-token"}}""")
    private fun profile() = json("""{"js":{"id":"42","auth":1,"blocked":0}}""")
    private fun connection(server: MockWebServer, path: String = "/portal.php") =
        Connection(server.url(path).toString(), mac = "00:1A:79:11:22:33",
            serial = "registered-serial", deviceId = "registered-id", deviceId2 = "registered-id2",
            signature = "registered-signature")

    @Test fun endpointVariantsKeepConfiguredOriginAndPrefix() {
        val urls = StalkerEndpoints.candidates("https://example.test:8443/prefix/c/")
        assertEquals(listOf("/prefix/c/portal.php", "/prefix/portal.php",
            "/prefix/server/load.php", "/prefix/stalker_portal/server/load.php"), urls.map { it.encodedPath })
        assertTrue(urls.all { it.scheme == "https" && it.host == "example.test" && it.port == 8443 })
        assertEquals(listOf("/stalker_portal/server/load.php", "/stalker_portal/portal.php"),
            StalkerEndpoints.candidates("https://example.test/stalker_portal/c/").map { it.encodedPath })
        assertEquals(1, StalkerEndpoints.candidates("https://example.test/server/load.php").size)
    }

    @Test fun concurrentAccessSharesOneHandshakeAndVerifiedProfile() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            StalkerApi(connection(server)).use { api ->
                List(4) { async { api.validateAccess() } }.awaitAll()
                assertEquals(2, server.requestCount)
                val first = server.takeRequest()
                assertEquals("handshake", first.requestUrl!!.queryParameter("action"))
                assertNull(first.getHeader("Authorization"))
                assertEquals("mac=00%3A1A%3A79%3A11%3A22%3A33", first.getHeader("Cookie"))
                val second = server.takeRequest()
                assertEquals("get_profile", second.requestUrl!!.queryParameter("action"))
                assertEquals("registered-serial", second.requestUrl!!.queryParameter("sn"))
                assertEquals("registered-id", second.requestUrl!!.queryParameter("device_id"))
                assertEquals("registered-id2", second.requestUrl!!.queryParameter("device_id2"))
                assertEquals("registered-signature", second.requestUrl!!.queryParameter("signature"))
                assertEquals("Bearer portal-token", second.getHeader("Authorization"))
                assertFalse(api.toString().contains("portal-token"))
                server.enqueue(handshake())
                server.enqueue(profile())
                api.validateAccess(refresh = true)
                assertEquals(4, server.requestCount)
            }
        }
    }

    @Test fun wrongPathCanTryFixedAlternativeButRefusalCannot() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(handshake())
            server.enqueue(profile())
            StalkerApi(connection(server, "/prefix/c/")).use { api ->
                api.validateAccess()
                assertEquals("/prefix/c/portal.php", server.takeRequest().requestUrl!!.encodedPath)
                assertEquals("/prefix/portal.php", server.takeRequest().requestUrl!!.encodedPath)
                assertEquals("/prefix/portal.php", server.takeRequest().requestUrl!!.encodedPath)
            }
        }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            StalkerApi(connection(server, "/prefix/c/")).use { api ->
                val error = try { api.validateAccess(); error("Expected denial") }
                    catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.AUTHENTICATION, error.reason)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun blockedAndUnverifiedProfilesAreNotSuccessful() = runBlocking {
        for (reply in listOf("""{"js":{"id":"42","blocked":1}}""",
            """{"js":{"id":"42","auth":0}}""", """{"js":{"unknown":true}}""")) {
            MockWebServer().use { server ->
                server.enqueue(handshake())
                server.enqueue(json(reply))
                StalkerApi(connection(server)).use { api ->
                    val error = try { api.validateAccess(); error("Expected denial") }
                        catch (e: ProviderException) { e }
                    assertEquals(ProviderFailure.AUTHENTICATION, error.reason)
                    assertEquals(2, server.requestCount)
                }
            }
        }
    }

    @Test fun redirectNeverForwardsMacOrToken() = runBlocking {
        MockWebServer().use { target ->
            MockWebServer().use { server ->
                server.enqueue(handshake())
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target.url("/other")))
                StalkerApi(connection(server)).use { api ->
                    val failure = try { api.validateAccess(); error("Expected rejection") }
                        catch (e: ProviderException) { e }
                    assertEquals(ProviderFailure.INVALID_RESPONSE, failure.reason)
                    assertEquals(0, target.requestCount)
                }
            }
        }
    }

    @Test fun liveCategoriesChannelsAndLinksReuseSessionAndRenewOnlyOnce() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":[{"id":"*","title":"All"},{"id":"7","title":"News"}]}"""))
            server.enqueue(json("""{"js":{"total_items":1,"data":[{"id":"ch-42","name":"News HD","number":"12","tv_genre_id":"7","xmltv_id":"news","logo":"logos/news.png","cmd":"ffmpeg http://localhost/ch/42"}]}}"""))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(json("""{"js":{"token":"renewed-token"}}"""))
            server.enqueue(profile())
            server.enqueue(json("""{"js":{"cmd":"ffmpeg https://media.test/a.m3u8?temporary=one"}}"""))
            server.enqueue(json("""{"js":{"cmd":"ffmpeg https://media.test/a.m3u8?temporary=two"}}"""))
            StalkerApi(connection(server, "/prefix/server/load.php")).use { api ->
                assertEquals(listOf(Category("7", "News")), api.liveCategories())
                val row = api.liveChannels().single()
                assertEquals("ch-42", row.id)
                assertEquals("news", row.epgId)
                assertEquals(server.url("/prefix/logos/news.png").toString(), row.logo)
                assertEquals("https://media.test/a.m3u8?temporary=one", api.liveStream(row.command).url)
                val second = api.liveStream(row.command)
                assertEquals("https://media.test/a.m3u8?temporary=two", second.url)
                assertTrue(second.headers.isEmpty())
                assertEquals(9, server.requestCount)
                val requests = List(9) { server.takeRequest() }
                assertEquals(listOf("handshake", "get_profile", "get_genres", "get_all_channels",
                    "create_link", "handshake", "get_profile", "create_link", "create_link"),
                    requests.map { it.requestUrl!!.queryParameter("action") })
                assertEquals("Bearer renewed-token", requests.last().getHeader("Authorization"))
                assertEquals(row.command, requests.last().requestUrl!!.queryParameter("cmd"))
            }
        }
    }

    @Test fun truncatedOrDuplicatedChannelListCannotBePublished() = runBlocking {
        for ((body, expected) in listOf(
            """{"js":{"total_items":2,"data":[{"id":"1","name":"A","cmd":"ffmpeg http://localhost/1"}]}}""" to ProviderFailure.INCOMPLETE,
            """{"js":{"data":[{"id":"1","name":"A","cmd":"a"},{"id":"1","name":"B","cmd":"b"}]}}""" to ProviderFailure.INCOMPLETE
        )) {
            MockWebServer().use { server ->
                server.enqueue(handshake()); server.enqueue(profile()); server.enqueue(json(body))
                StalkerApi(connection(server)).use { api ->
                    val failure = try { api.liveChannels(); error("Expected failure") }
                        catch (e: ProviderException) { e }
                    assertEquals(expected, failure.reason)
                }
            }
        }
    }

    @Test fun orderedLiveScanPublishesEachPageBeforeReadingTheNext() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(json("""{"js":{"total_items":3,"max_page_items":2,"data":[{"id":"1","name":"A","cmd":"a"},{"id":"2","name":"B","cmd":"b"}]}}"""))
            server.enqueue(json("""{"js":{"total_items":3,"max_page_items":2,"data":[{"id":"3","name":"C","cmd":"c"}]}}"""))
            StalkerApi(connection(server)).use { api ->
                val pages = mutableListOf<List<String>>()
                api.scanLiveChannels { rows ->
                    pages.add(rows.map { it.id })
                    assertEquals(2 + pages.size, server.requestCount)
                }
                assertEquals(listOf(listOf("1", "2"), listOf("3")), pages)
                val requests = List(4) { server.takeRequest() }
                assertEquals(listOf("1", "2"), requests.takeLast(2).map { it.requestUrl!!.queryParameter("p") })
                assertTrue(requests.takeLast(2).all {
                    it.requestUrl!!.queryParameter("action") == "get_ordered_list" &&
                        it.requestUrl!!.queryParameter("genre") == "*"
                })
            }
        }
    }

    @Test fun unsupportedFirstPageFallsBackToFullListWithoutRepeatingAuthentication() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(json("""{"js":{"data":[{"id":"1","name":"A","cmd":"a"}]}}"""))
            StalkerApi(connection(server)).use { api ->
                val ids = mutableListOf<String>()
                api.scanLiveChannels { ids.addAll(it.map { row -> row.id }) }
                assertEquals(listOf("1"), ids)
                assertEquals(4, server.requestCount)
                assertEquals(listOf("handshake", "get_profile", "get_ordered_list", "get_all_channels"),
                    List(4) { server.takeRequest().requestUrl!!.queryParameter("action") })
            }
        }
    }

    @Test fun repeatedPageOrChangedTotalStopsScanWithoutFallback() = runBlocking {
        for (second in listOf(
            """{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"1","name":"A","cmd":"a"}]}}""",
            """{"js":{"total_items":3,"max_page_items":1,"data":[{"id":"2","name":"B","cmd":"b"}]}}""",
            """{"js":{"total_items":2,"max_page_items":1,"data":[]}}"""
        )) {
            MockWebServer().use { server ->
                server.enqueue(handshake()); server.enqueue(profile())
                server.enqueue(json("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"1","name":"A","cmd":"a"}]}}"""))
                server.enqueue(json(second))
                StalkerApi(connection(server)).use { api ->
                    var staged = 0
                    val failure = try { api.scanLiveChannels { staged += it.size }; error("Expected incomplete scan") }
                        catch (e: ProviderException) { e }
                    assertEquals(ProviderFailure.INCOMPLETE, failure.reason)
                    assertEquals(1, staged)
                    assertEquals(4, server.requestCount)
                }
            }
        }
    }

    @Test fun unknownTotalRequiresEmptyTerminalPage() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(json("""{"js":{"data":[{"id":"1","name":"A","cmd":"a"}]}}"""))
            server.enqueue(json("""{"js":{"data":[{"id":"2","name":"B","cmd":"b"}]}}"""))
            server.enqueue(json("""{"js":{"data":[]}}"""))
            StalkerApi(connection(server)).use { api ->
                val ids = mutableListOf<String>()
                api.scanLiveChannels { ids.addAll(it.map { row -> row.id }) }
                assertEquals(listOf("1", "2"), ids)
                assertEquals(5, server.requestCount)
            }
        }
    }

    @Test fun nativeEpgPreservesUtcAndOnlyExplicitArchiveMarks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(json("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"rec1","ch_id":"42","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"Past","mark_archive":1}]}}"""))
            server.enqueue(json("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"rec2","ch_id":"42","start_timestamp":1800003600,"stop_timestamp":1800007200,"name":"Later","mark_archive":0}]}}"""))
            server.enqueue(json("""{"js":{"cmd":"ffmpeg https://media.test/recording.ts"}}"""))
            StalkerApi(connection(server)).use { api ->
                val rows = api.epgDay("42", "2027-01-15")
                assertEquals(2, rows.size)
                assertEquals(1_800_000_000_000L, rows[0].startMs)
                assertTrue(rows[0].archived)
                assertFalse(rows[1].archived)
                assertEquals("https://media.test/recording.ts", api.archiveStream(rows[0].id).url)
                val requests = List(5) { server.takeRequest() }
                assertEquals("epg", requests[2].requestUrl!!.queryParameter("type"))
                assertEquals("42", requests[2].requestUrl!!.queryParameter("ch_id"))
                assertEquals("2", requests[3].requestUrl!!.queryParameter("p"))
                assertEquals("tv_archive", requests[4].requestUrl!!.queryParameter("type"))
                assertEquals("auto /media/rec1.mpg", requests[4].requestUrl!!.queryParameter("cmd"))
            }
        }
    }

    @Test fun nativeEpgRejectsWrongChannelAndDoesNotInventArchiveMark() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(json("""{"js":{"total_items":1,"data":[{"id":"x","ch_id":"99","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"Wrong","mark_archive":1}]}}"""))
            StalkerApi(connection(server)).use { api ->
                val failure = try { api.epgDay("42", "2027-01-15"); error("Expected invalid channel") }
                    catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure.reason)
                server.enqueue(json("""{"js":{"total_items":1,"data":[{"id":"x","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"No channel","mark_archive":1}]}}"""))
                assertFalse(api.epgDay("42", "2027-01-15").single().archived)
            }
        }
    }

    @Test fun bulkAndShortEpgUseScopedChannelsAndSameSession() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake()); server.enqueue(profile())
            server.enqueue(json("""{"js":{"data":{"42":[{"id":"a","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"A"}],"43":[{"id":"b","ch_id":"43","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"B","mark_archive":1}]}}}"""))
            server.enqueue(json("""{"js":[{"id":"c","ch_id":"42","start_timestamp":1800003600,"stop_timestamp":1800007200,"name":"Next"}]}"""))
            StalkerApi(connection(server)).use { api ->
                val bulk = api.bulkEpg()
                assertEquals(setOf("42", "43"), bulk.keys)
                assertFalse(bulk.getValue("42").single().archived)
                assertTrue(bulk.getValue("43").single().archived)
                assertEquals("Next", api.shortEpg("42").single().title)
                val calls = List(4) { server.takeRequest() }
                assertEquals("get_epg_info", calls[2].requestUrl!!.queryParameter("action"))
                assertEquals("6", calls[2].requestUrl!!.queryParameter("period"))
                assertEquals("get_short_epg", calls[3].requestUrl!!.queryParameter("action"))
                assertEquals("42", calls[3].requestUrl!!.queryParameter("ch_id"))
            }
        }
    }

    @Test fun closedSessionCannotBeReused() = runBlocking {
        MockWebServer().use { server ->
            val api = StalkerApi(connection(server))
            api.close()
            val failure = try { api.validateAccess(); error("Expected closed client") }
                catch (e: ProviderException) { e }
            assertEquals(ProviderFailure.UNSUPPORTED, failure.reason)
            assertEquals(0, server.requestCount)
        }
    }
    @Test fun vodPagesKeepProviderIdsExcludeLegacySeriesAndResolveFreshLinks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":{"data":[{"id":"*","title":"All"},{"id":"7","name":"Films"}]}}"""))
            server.enqueue(json("""{"js":{"total_items":"3","max_page_items":"2","data":[{"id":"movie-x","name":"Film","category_id":"7","cmd":"ffmpeg http://localhost/vod/42","pic":"covers/a.jpg","description":"Plot","genres_str":"Drama, Crime","year":"2020","rating_imdb":"0","rating_kinopoisk":"8.1","tmdb_id":"123","imdb_id":"tt1234567"},{"id":"legacy-x","name":"Legacy show","is_series":"1","series":[1,2],"cmd":"legacy-command"}]}}"""))
            server.enqueue(json("""{"js":{"total_items":3,"max_page_items":2,"data":[{"id":"movie-y","name":"Another","cmd":"provider-command"}]}}"""))
            server.enqueue(json("""{"js":{"cmd":"ffmpeg https://media.test/movie.mp4?token=one"}}"""))
            server.enqueue(json("""{"js":"ffmpeg https://media.test/movie.mp4?token=two"}"""))
            StalkerApi(connection(server, "/prefix/server/load.php")).use { api ->
                assertEquals(listOf(VodCategory("7", "Films")), api.movieCategories())
                val first = api.moviePage("7", 1)
                assertEquals(2, first.rawCount)
                assertEquals(3L, first.total)
                assertEquals(2, first.pageSize)
                val movie = first.movies.single()
                val item = movie.item("source")
                assertEquals(VodKey("source", MediaKind.MOVIE, "movie-x"), item.key)
                assertEquals("7", item.categoryId)
                assertEquals(server.url("/prefix/covers/a.jpg").toString(), item.poster)
                assertEquals("Plot", item.overview)
                assertEquals(2020, item.year)
                assertEquals(8.1, item.rating!!, 0.001)
                assertEquals(listOf("Drama", "Crime"), item.providerMetadata.genres)
                assertEquals(ExternalMediaIds(MetadataKind.MOVIE, 123, "tt1234567"), item.providerMetadata.externalIds)
                assertFalse(movie.toString().contains("localhost"))
                assertEquals("movie-y", api.moviePage("7", 2).movies.single().id)
                val one = api.movieStream(movie)
                val two = api.movieStream(movie)
                assertNotEquals(one.url, two.url)
                assertFalse(one.headers.keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) })
                assertEquals(7, server.requestCount)
                repeat(2) { server.takeRequest() }
                val category = server.takeRequest().requestUrl!!
                assertEquals("vod", category.queryParameter("type"))
                assertEquals("get_categories", category.queryParameter("action"))
                val page = server.takeRequest().requestUrl!!
                assertEquals("vod", page.queryParameter("type"))
                assertEquals("get_ordered_list", page.queryParameter("action"))
                assertEquals("7", page.queryParameter("category"))
                assertEquals("1", page.queryParameter("p"))
                assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("p"))
                repeat(2) {
                    val request = server.takeRequest()
                    assertEquals("vod", request.requestUrl!!.queryParameter("type"))
                    assertEquals("create_link", request.requestUrl!!.queryParameter("action"))
                    assertEquals(movie.command, request.requestUrl!!.queryParameter("cmd"))
                    assertEquals("Bearer portal-token", request.getHeader("Authorization"))
                }
            }
        }
    }

    @Test fun vodRejectsInvalidCountsAndDuplicateIdsAndDoesNotUseOriginalCommand() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":{"total_items":2,"max_page_items":2,"data":[{"id":"a","name":"A","cmd":"https://media.test/a"}]}}"""))
            server.enqueue(json("""{"js":{"data":[{"id":"a","name":"A","cmd":"https://media.test/a"},{"id":"a","name":"B","cmd":"https://media.test/b"}]}}"""))
            server.enqueue(json("""{"js":[{"id":"a","name":"A","cmd":"https://media.test/a","pic":"https://media.test/poster?token=secret"},{"id":"s","name":"Series","series":[1],"cmd":"x"}]}"""))
            server.enqueue(json("""{"js":{"cmd":"ffmpeg http://localhost/a"}}"""))
            StalkerApi(connection(server)).use { api ->
                repeat(2) {
                    val error = try { api.moviePage(null, 1); error("Expected incomplete page") }
                        catch (e: ProviderException) { e }
                    assertEquals(ProviderFailure.INCOMPLETE, error.reason)
                }
                val page = api.moviePage(null, 1)
                assertEquals(2, page.rawCount)
                assertNull(page.total)
                val movie = page.movies.single()
                assertNull(movie.item("source").poster)
                val error = try { api.movieStream(movie); error("Expected invalid stream") }
                    catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.INVALID_RESPONSE, error.reason)
                assertEquals(6, server.requestCount)
            }
        }
    }


    @Test fun modernSeriesUsesLazySeasonAndEpisodeRoutesAndFreshLinks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":[{"id":"7","title":"Series"}]}"""))
            server.enqueue(json("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"42","name":"Show","category_id":"7","tmdb":"456","imdb":"tt7654321"}]}}"""))
            server.enqueue(json("""{"js":[{"id":"season-x","name":"Season 2","season_number":2,"tmdb_id":"987"}]}"""))
            server.enqueue(json("""{"js":[{"id":"episode-x","name":"Episode 4","episode_number":4,"cmd":"opaque-episode"}]}"""))
            server.enqueue(json("""{"js":{"cmd":"https://media.test/episode.mp4?token=1"}}"""))
            StalkerApi(connection(server)).use { api ->
                val ns = StalkerApi.SeriesNamespace.MODERN
                assertEquals(listOf(VodCategory("7", "Series")), api.seriesCategories(ns))
                val title = api.seriesPage(ns, 1, categoryId = "7").rows.single()
                assertEquals("42", title.id)
                assertEquals(ExternalMediaIds(MetadataKind.TV, 456, "tt7654321"), title.metadata.externalIds)
                val season = api.seriesPage(ns, 1, seriesId = title.id).rows.single()
                assertEquals(2, season.seasonNumber)
                assertNull(season.metadata.externalIds)
                assertEquals(5, server.requestCount)
                val page = api.seriesPage(ns, 1, seriesId = title.id, seasonId = season.id)
                assertTrue(page.unpagedArray)
                val episode = page.rows.single()
                assertEquals(4, episode.episodeNumber)
                assertEquals("https://media.test/episode.mp4?token=1", api.episodeStream(episode.command!!).url)
                val requests = List(7) { server.takeRequest().requestUrl!! }
                assertEquals("series", requests[2].queryParameter("type"))
                assertEquals("get_categories", requests[2].queryParameter("action"))
                assertEquals("7", requests[3].queryParameter("category"))
                assertEquals("42", requests[4].queryParameter("movie_id"))
                assertEquals("0", requests[4].queryParameter("season_id"))
                assertEquals("season-x", requests[5].queryParameter("season_id"))
                assertEquals("0", requests[5].queryParameter("episode_id"))
                assertEquals("vod", requests[6].queryParameter("type"))
                assertEquals("", requests[6].queryParameter("series"))
                assertEquals("opaque-episode", requests[6].queryParameter("cmd"))
            }
        }
    }

    @Test fun legacySeriesExcludesFilmsAndUsesProviderEpisodeNumbers() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":[{"id":"42","name":"Legacy","is_series":"1","series":[2,5],"cmd":"legacy-command"},{"id":"movie","name":"Film","cmd":"movie-command"}]}"""))
            server.enqueue(json("""{"js":[{"id":"wrong","name":"Other","is_series":1,"series":[1],"cmd":"wrong"},{"id":"42","name":"Legacy","is_series":1,"series":[2,5],"cmd":"legacy-command"}]}"""))
            server.enqueue(json("""{"js":"https://media.test/legacy.mp4"}"""))
            StalkerApi(connection(server)).use { api ->
                val ns = StalkerApi.SeriesNamespace.LEGACY
                val root = api.seriesPage(ns, 1)
                assertEquals(2, root.rawCount)
                val title = root.rows.single()
                assertEquals(listOf(2, 5), title.episodeNumbers)
                val details = api.seriesPage(ns, 1, seriesId = "42").rows.single()
                assertEquals("42", details.id)
                assertEquals("https://media.test/legacy.mp4", api.episodeStream(details.command!!, 5).url)
                val requests = List(5) { server.takeRequest().requestUrl!! }
                assertEquals("vod", requests[2].queryParameter("type"))
                assertEquals("42", requests[3].queryParameter("movie_id"))
                assertNull(requests[3].queryParameter("season_id"))
                assertEquals("5", requests[4].queryParameter("series"))
                assertEquals("legacy-command", requests[4].queryParameter("cmd"))
            }
        }
    }

    @Test fun lateMalformedPageRetriesSamePageWithoutLosingVerifiedPrefix() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            server.enqueue(json("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"1","name":"One","cmd":"one"}]}}"""))
            repeat(3) { server.enqueue(json("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"2","name":"Broken"}]}}""")) }
            StalkerApi(connection(server)).use { api ->
                val ids = mutableListOf<String>()
                val attempts = mutableListOf<Int>()
                val failure = try {
                    api.scanLiveChannels(retryPages = true, onAttempt = { attempts.add(it) }) { rows ->
                        ids.addAll(rows.map { it.id })
                    }
                    error("Expected invalid response")
                } catch (e: ProviderException) { e.reason }
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure)
                assertEquals(listOf("1"), ids)
                assertEquals(listOf(1, 2), attempts)
                assertEquals(6, server.requestCount)
                val requests = List(6) { server.takeRequest().requestUrl!! }
                assertEquals(listOf("1", "2", "2", "2"), requests.drop(2).map { it.queryParameter("p") })
            }
        }
    }

    @Test fun stableStrideCanReadBeyondOneBrokenPageWithoutCertifyingCompletion() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(handshake())
            server.enqueue(profile())
            fun page(id: String) = json("""{"js":{"total_items":4,"max_page_items":1,"data":[{"id":"$id","name":"Channel $id","cmd":"cmd$id"}]}}""")
            server.enqueue(page("1"))
            repeat(3) { server.enqueue(json("""{"js":{"total_items":4,"max_page_items":1,"data":[{"id":"2","name":"Broken"}]}}""")) }
            server.enqueue(page("3"))
            server.enqueue(page("4"))
            StalkerApi(connection(server)).use { api ->
                val ids = mutableListOf<String>()
                val gaps = mutableListOf<Int>()
                val failure = try {
                    api.scanLiveChannels(retryPages = true, continueAfterGap = true,
                        onGap = { p, _ -> gaps.add(p) }) { rows -> ids.addAll(rows.map { it.id }) }
                    error("A gap must never certify completion")
                } catch (e: ProviderException) { e.reason }
                assertEquals(ProviderFailure.INVALID_RESPONSE, failure)
                assertEquals(listOf("1", "3", "4"), ids)
                assertEquals(listOf(2), gaps)
                assertEquals(8, server.requestCount)
            }
        }
    }

}
