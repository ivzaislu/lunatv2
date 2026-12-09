package app.lunatv.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SeriesEpisodeQueueTest {
    private val series = VodKey("source", MediaKind.SERIES, "series")
    private fun episode(season: Int, n: Int) = VodItem(
        VodKey(series.sourceId, MediaKind.EPISODE, "$season:$n"), "Episode $n",
        parentSeriesId = series.mediaId, season = season, episode = n)
    private inner class Repo : VodCatalogRepository {
        override val sourceId = series.sourceId
        val requests = mutableListOf<Pair<Int, String?>>()
        override suspend fun categories(kind: MediaKind) = emptyList<VodCategory>()
        override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) = VodPage(emptyList())
        override suspend fun details(key: VodKey): VodItem = error("not needed")
        override suspend fun seasons(series: VodKey) = listOf(VodSeason(3), VodSeason(1), VodSeason(2))
        override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
            assertEquals(this@SeriesEpisodeQueueTest.series, series)
            requests.add(season to cursor?.opaque)
            return when (season) {
                1 -> if (cursor == null) VodPage(listOf(episode(1, 1)), PageCursor("next"))
                    else VodPage(listOf(episode(1, 2)))
                2 -> VodPage(emptyList())
                3 -> VodPage(listOf(episode(3, 1)))
                else -> error("unexpected season")
            }
        }
    }

    @Test fun followsPagesButNeverAdvancesToAnotherSeason() = runBlocking {
        val repo = Repo()
        val queue = SeriesEpisodeQueue(repo)
        assertEquals(episode(1, 2), queue.next(episode(1, 1)))
        assertEquals(listOf(1 to null, 1 to "next"), repo.requests)
        repo.requests.clear()
        assertNull(queue.next(episode(1, 2)))
        assertEquals(listOf(1 to null, 1 to "next"), repo.requests)
        assertNull(queue.next(episode(3, 1)))
    }

    @Test fun missingEpisodeCannotJumpIntoAnotherSeason() = runBlocking {
        val repo = Repo()
        try {
            SeriesEpisodeQueue(repo).next(episode(1, 99))
            fail("Missing current episode must not advance")
        } catch (_: IllegalArgumentException) {
            assertTrue(repo.requests.all { it.first == 1 })
        }
    }
}
