package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StalkerSeriesRepositoryTest {
    private fun MockWebServer.reply(body: String) { enqueue(MockResponse().setBody(body)) }
    private fun MockWebServer.auth() {
        reply("""{"js":{"token":"portal-token"}}""")
        reply("""{"js":{"id":"registered","auth":1}}""")
    }
    private fun api(server: MockWebServer) = StalkerApi(
        Connection(server.url("/portal.php").toString(), mac = "00:1A:79:11:22:33"))

    @Test fun modernAndLegacyIdsDoNotCollideAndOnlySelectedSeasonLoads() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"7","title":"Shows"}]}""")
            server.reply("""{"js":[{"id":"7","title":"Classic"}]}""")
            server.reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"42","name":"Modern"}]}}""")
            server.reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"42","name":"Legacy","is_series":1,"series":[2,5],"cmd":"legacy-command"}]}}""")
            server.reply("""{"js":[{"id":"s1","name":"Season 1"},{"id":"s3","season_number":3,"name":"Third"}]}""")
            server.reply("""{"js":[{"id":"e4","episode_number":4,"name":"Fourth","cmd":"cmd4"},{"id":"e8","name":"Episode 8","cmd":"cmd8"}]}""")
            server.reply("""{"js":{"cmd":"https://media.test/episode.mp4?token=one"}}""")
            server.reply("""{"js":"https://media.test/episode.mp4?token=two"}""")
            server.reply("""{"js":"https://media.test/legacy.mp4"}""")
            api(server).use { client ->
                val repository = StalkerSeriesRepository("source", "rev", { client })
                val categories = repository.categories(MediaKind.SERIES)
                assertEquals(2, categories.size)
                assertNotEquals(categories[0].id, categories[1].id)
                val first = repository.page(MediaKind.SERIES, null, null)
                val modern = first.items.single()
                val legacy = repository.page(MediaKind.SERIES, null, first.next).items.single()
                assertNotEquals(modern.key, legacy.key)
                assertEquals("Modern", repository.details(modern.key).title)
                assertEquals(listOf(1, 3), repository.seasons(modern.key).map { it.number })
                assertEquals(7, server.requestCount)
                val episodes = repository.episodes(modern.key, 3, null).items
                assertEquals(listOf(4, 8), episodes.map { it.episode })
                assertTrue(episodes.all { it.parentSeriesId == modern.key.mediaId && it.season == 3 })
                assertEquals(episodes[1], SeriesEpisodeQueue(repository).next(episodes[0]))
                assertNull(SeriesEpisodeQueue(repository).next(episodes[1]))
                assertNotEquals(repository.resolve(episodes[0].key).url, repository.resolve(episodes[0].key).url)
                assertEquals(listOf(1), repository.seasons(legacy.key).map { it.number })
                val old = repository.episodes(legacy.key, 1, null).items
                assertEquals(listOf(2, 5), old.map { it.episode })
                assertEquals("https://media.test/legacy.mp4", repository.resolve(old[1].key).url)
                assertEquals(11, server.requestCount)
                val requests = List(11) { server.takeRequest().requestUrl!! }
                assertEquals("0", requests[6].queryParameter("season_id"))
                assertEquals("s3", requests[7].queryParameter("season_id"))
                assertEquals("", requests[8].queryParameter("series"))
                assertEquals("5", requests[10].queryParameter("series"))
            }
        }
    }

    @Test fun coldEpisodeHistoryLoadsOnlyItsSeasonAndRequiresExactEpisodeKey() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"s1","season_number":1},{"id":"s2","season_number":2}]}""")
            server.reply("""{"js":[{"id":"e:9","episode_number":9,"name":"Nine","cmd":"opaque"}]}""")
            server.reply("""{"js":"https://media.test/nine.mp4"}""")
            api(server).use { client ->
                val repository = StalkerSeriesRepository("source", "rev", { client })
                val key = VodKey("source", MediaKind.EPISODE, "MODERN:show:2:id:e%3A9")
                val item = repository.details(key)
                assertEquals("MODERN:show", item.parentSeriesId)
                assertEquals(2, item.season)
                assertEquals(9, item.episode)
                assertEquals("https://media.test/nine.mp4", repository.resolve(key).url)
                val error = try {
                    repository.details(key.copy(mediaId = "MODERN:show:2:id:wrong"))
                    error("Expected unavailable")
                } catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.UNSUPPORTED, error.reason)
                val requests = List(5) { server.takeRequest().requestUrl!! }
                assertEquals("show", requests[2].queryParameter("movie_id"))
                assertEquals("s2", requests[3].queryParameter("season_id"))
                assertEquals("opaque", requests[4].queryParameter("cmd"))
            }
        }
    }

    @Test fun explicitlyUnsupportedModernCatalogStillAllowsLegacyButAuthFailureDoesNot() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.enqueue(MockResponse().setResponseCode(404))
            server.reply("""{"js":[{"id":"7","title":"Legacy"}]}""")
            server.reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"a","name":"Old","is_series":1,"series":[1],"cmd":"c"}]}}""")
            api(server).use { client ->
                val repository = StalkerSeriesRepository("source", "rev", { client })
                assertEquals("LEGACY:7", repository.categories(MediaKind.SERIES).single().id)
                assertEquals("LEGACY:a", repository.page(MediaKind.SERIES, null, null).items.single().key.mediaId)
                assertEquals(5, server.requestCount)
            }
        }
        MockWebServer().use { server ->
            server.auth()
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setResponseCode(403))
            api(server).use { client ->
                val repository = StalkerSeriesRepository("source", "rev", { client })
                val error = try { repository.categories(MediaKind.SERIES); error("Expected auth failure") }
                    catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.AUTHENTICATION, error.reason)
                assertEquals(4, server.requestCount)
            }
        }
    }
    @Test fun coldFavoriteUsesSavedTitleAndExactSeasonRouteWithoutCatalogueScan() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"season-7","season_number":7}]}""")
            server.reply("""{"js":[{"id":"episode-2","episode_number":2,"name":"Two","cmd":"opaque"}]}""")
            server.reply("""{"js":"https://media.test/two.mp4"}""")
            api(server).use { client ->
                val key = VodKey("source", MediaKind.SERIES, "MODERN:late-show")
                val repository = StalkerSeriesRepository("source", "rev", { client },
                    savedSeries = VodItem(key, "Saved show"))
                assertEquals("Saved show", repository.details(key).title)
                assertEquals(listOf(7), repository.seasons(key).map { it.number })
                val episode = repository.episodes(key, 7, null).items.single()
                assertEquals(key.mediaId, episode.parentSeriesId)
                assertEquals("https://media.test/two.mp4", repository.resolve(episode.key).url)
                assertEquals(5, server.requestCount)
                repeat(2) { server.takeRequest() }
                val headers = server.takeRequest().requestUrl!!
                assertEquals("late-show", headers.queryParameter("movie_id"))
                assertEquals("0", headers.queryParameter("season_id"))
                val children = server.takeRequest().requestUrl!!
                assertEquals("late-show", children.queryParameter("movie_id"))
                assertEquals("season-7", children.queryParameter("season_id"))
            }
        }
    }

}
