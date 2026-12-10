package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class VPortalSeriesRepositoryTest {
    private fun MockWebServer.reply(json: String) = enqueue(MockResponse().setBody(json))
    private fun repository(server: MockWebServer, saved: VodItem? = null): VPortalSeriesRepository {
        val api = VPortalApi(Connection(server.url("/").toString(), portalKey = "secret"))
        return VPortalSeriesRepository("source", "revision", { api }, savedSeries = saved)
    }

    @Test fun distinctSeasonRoutesKeepTheirOwnKeysAndLoadOnlySelectedSeries() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","count":2,"items":[
                {"type":"multistream","fid":"shared","title":"Show Season 1","request":{"cmd":"season","fid":"shared","season":1}},
                {"type":"multistream","fid":"shared","title":"Show Season 2","request":{"cmd":"season","fid":"shared","season":2}}]}""")
            val series = repo.queryPage(MediaKind.SERIES, null, VodQuery(text = "Show"), null).items
            assertEquals(2, series.size)
            assertNotEquals(series[0].key, series[1].key)
            assertEquals(1, server.requestCount)
            server.reply("""{"type":"multistream","items":[{"type":"stream","fid":"e7","title":"Episode 7","request":{"cmd":"play","fid":"e7"}},{"type":"stream","fid":"e8","title":"Another episode","request":{"cmd":"play","fid":"e8"}}]}""")
            assertEquals(listOf(2), repo.seasons(series[1]).map { it.number })
            val episodes = repo.episodes(series[1].key, 2, null).items
            assertEquals(listOf(7, 8), episodes.map { it.episode })
            assertTrue(episodes.all { it.parentSeriesId == series[1].key.mediaId })
            assertEquals(2, server.requestCount)
            assertEquals(episodes[1], SeriesEpisodeQueue(repo).next(episodes[0]))
            server.reply("""{"type":"stream","url":"https://stream.test/fresh"}""")
            assertEquals("https://stream.test/fresh", repo.resolve(episodes[0]).url)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun standaloneEpisodeRestoresExactParentAfterRepositoryRecreation() = runBlocking {
        MockWebServer().use { server ->
            val root = """{"type":"category","items":[{"type":"multistream","title":"Show","request":{"cmd":"show","fid":"s"}}]}"""
            val episodePage = """{"type":"multistream","items":[{"type":"stream","title":"Episode 7","request":{"cmd":"play","fid":"e7"}}]}"""
            val repo = repository(server)
            server.reply(root.replace("\"items\"", "\"count\":1,\"items\""))
            val series = repo.queryPage(MediaKind.SERIES, null, VodQuery(text = "Show"), null).items.single()
            server.reply(episodePage)
            repo.seasons(series)
            val episode = repo.episodes(series.key, 1, null).items.single()
            val saved = LibraryItem.vod(episode)
            assertEquals("Show", saved.lookupTitle)
            assertEquals("Episode 7", saved.title)
            val parent = VodItem(series.key, requireNotNull(saved.lookupTitle))
            val restored = repository(server, parent)
            server.reply(root) // server does not report the completeness of search
            server.reply(episodePage)
            assertEquals(episode.key, restored.details(episode.key).key)
            server.reply("""{"type":"stream","url":"https://stream.test/new"}""")
            assertEquals("https://stream.test/new", restored.resolve(episode.key).url)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun numberedFlickSeasonsShareCardAndFetchOnlyChosenSeason() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"фильмы","request":{"cmd":"flicks","fid":1}},{"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}}]}""")
            val matches = """{"type":"category","count":3,"items":[
                {"type":"multistream","title":"Шоу. Сезон 10.","year":2025,"request":{"cmd":"flick","fid":10}},
                {"type":"multistream","title":"Шоу. Сезон 2.","request":{"cmd":"flick","fid":2}},
                {"type":"multistream","title":"Другое шоу. Сезон 1.","request":{"cmd":"flick","fid":1}}]}"""
            server.reply(matches)
            val series = repo.page(MediaKind.SERIES, null, null).items.first()
            assertEquals("Шоу", series.title)
            assertEquals(2, server.requestCount)
            server.reply(matches)
            assertEquals(listOf(2,10), repo.seasons(series).map { it.number })
            assertEquals(3, server.requestCount)
            server.reply("""{"type":"multistream","title":"Шоу. Сезон 10.","items":[{"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":100}}]}""")
            val episode = repo.episodes(series.key, 10, null).items.single()
            assertEquals(10, episode.season)
            assertEquals(series.key.mediaId, episode.parentSeriesId)
            assertEquals("Шоу", episode.parentSeriesTitle)
            assertEquals(4, server.requestCount)
            server.reply("""{"type":"multistream","title":"Шоу. Сезон 2.","items":[{"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":200}}]}""")
            assertEquals(2, repo.episodes(series.key, 2, null).items.single().season)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun repeatedNumberedSeasonRoutesKeepEveryEpisodeAndContinueWithinVariant() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}}]}""")
            val matches = """{"type":"category","items":[
                {"type":"multistream","title":"Шоу. Сезон 8.","request":{"cmd":"flick","fid":80}},
                {"type":"multistream","title":"Шоу. Сезон 10.","request":{"cmd":"flick","fid":100}},
                {"type":"multistream","title":"Шоу. Сезон 8.","request":{"cmd":"flick","fid":81}},
                {"type":"multistream","title":"Шоу. Сезон 8.","request":{"cmd":"flick","fid":80}}]}"""
            server.reply(matches)
            val series = repo.page(MediaKind.SERIES, null, null).items.single()
            server.reply(matches)
            val seasons = repo.seasons(series)
            assertEquals(listOf(8, 10), seasons.map { it.number })
            assertTrue(seasons.none { it.partialList })
            assertEquals(3, server.requestCount)
            val first = """{"type":"multistream","title":"Шоу. Сезон 8.","items":[
                {"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":801}},
                {"type":"stream","title":"Серия 2","request":{"cmd":"flick","fid":802}}]}"""
            val second = """{"type":"multistream","title":"Шоу. Сезон 8.","items":[
                {"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":811}},
                {"type":"stream","title":"Серия 2","request":{"cmd":"flick","fid":812}},
                {"type":"stream","title":"Серия 3","request":{"cmd":"flick","fid":813}}]}"""
            server.reply(first)
            server.reply(second)
            val episodes = repo.episodes(series.key, 8, null).items
            assertEquals(listOf(1, 1, 2, 2, 3), episodes.map { it.episode })
            assertEquals(listOf(1, 2, 1, 2, 2), episodes.map { it.episodeVariant })
            assertEquals(5, episodes.map { it.key }.distinct().size)
            assertEquals(5, server.requestCount)
            val queue = SeriesEpisodeQueue(repo)
            assertEquals(episodes[2], queue.next(episodes[0]))
            assertEquals(episodes[3], queue.next(episodes[1]))
            assertEquals(episodes[4], queue.next(episodes[3]))
            assertNull(queue.next(episodes[2]))
            assertEquals(episodes[1], repo.details(episodes[1].key))
            assertEquals(5, server.requestCount)
            val restored = repository(server, VodItem(series.key, series.providerTitle))
            server.reply(matches)
            server.reply(first)
            server.reply(second)
            assertEquals(episodes[1].key, restored.details(episodes[1].key).key)
            assertEquals(8, server.requestCount)
        }
    }

    @Test fun shortGlobalSearchWithoutCountReturnsGroupedNumberedSeries() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","items":[
                {"type":"multistream","title":"Шоу. Сезон 1.","request":{"cmd":"flick","fid":11}},
                {"type":"multistream","title":"Шоу. Сезон 2.","request":{"cmd":"flick","fid":22}},
                {"type":"stream","title":"Шоу фильм","request":{"cmd":"flick","fid":3}}]}""")
            val page = repo.queryPage(MediaKind.SERIES, null, VodQuery(text = "Шоу"), null)
            assertEquals("Шоу", page.items.single().title)
            assertNull(page.next)
            assertNull(page.total)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun incompleteSearchKeepsOriginalSeasonWithoutInventingTotal() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}}]}""")
            server.reply("""{"type":"category","count":1,"items":[{"type":"multistream","title":"Шоу. Сезон 10.","request":{"cmd":"flick","fid":10}}]}""")
            val series = repo.page(MediaKind.SERIES, null, null).items.single()
            server.reply("""{"type":"category","count":1,"items":[{"type":"multistream","title":"Шоу. Сезон 2.","request":{"cmd":"flick","fid":22}}]}""")
            val seasons = repo.seasons(series)
            assertEquals(listOf(10), seasons.map { it.number })
            assertTrue(seasons.single().partialList)
            server.reply("""{"type":"multistream","title":"Шоу. Сезон 10.","items":[{"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":100}}]}""")
            assertEquals(10, repo.episodes(series.key, 10, null).items.single().season)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun seasonSearchRateLimitDoesNotStartFallbackEpisodeRequests() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}}]}""")
            server.reply("""{"type":"category","count":1,"items":[{"type":"multistream","title":"Шоу. Сезон 10.","request":{"cmd":"flick","fid":10}}]}""")
            val series = repo.page(MediaKind.SERIES, null, null).items.single()
            server.enqueue(MockResponse().setResponseCode(429))
            try { repo.seasons(series); fail("Expected rate limit") }
            catch (e: ProviderException) { assertEquals(ProviderFailure.RATE_LIMIT, e.reason) }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun nestedSeasonsAndEpisodeContinuationPreserveScope() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"Shows","request":{"cmd":"shows"}}]}""")
            server.reply("""{"type":"category","items":[{"type":"multistream","title":"Show","request":{"cmd":"show","fid":"s"}}]}""")
            val series = repo.page(MediaKind.SERIES, null, null).items.single()
            server.reply("""{"type":"multistream","items":[{"type":"category","title":"Season 2","request":{"cmd":"season","fid":"s","season":2}}]}""")
            server.reply("""{"type":"category","count":2,"items":[{"type":"stream","title":"Episode 1","request":{"cmd":"play","fid":"e1"}},{"type":"next","request":{"offset":1}}]}""")
            server.reply("""{"type":"category","count":2,"items":[{"type":"stream","title":"Episode 2","url":"https://stream.test/expired","fid":"e2"}]}""")
            assertEquals(listOf(2), repo.seasons(series).map { it.number })
            val episodes = repo.episodes(series.key, 2, null).items
            assertEquals(listOf(1, 2), episodes.map { it.episode })
            assertFalse(episodes[1].providerRoute!!.contains("expired"))
            assertEquals(5, server.requestCount)
            assertEquals(episodes[0], repo.details(episodes[0].key))
        }
    }
}
