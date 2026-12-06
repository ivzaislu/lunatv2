package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class VodRepositoryTest {
    private val movie = VodItem(VodKey("a", MediaKind.MOVIE, "m"), "Film")
    private val series = VodKey("a", MediaKind.SERIES, "s")
    private val episode = VodItem(VodKey("a", MediaKind.EPISODE, "e"), "Episode",
        parentSeriesId = "s", season = 1, episode = 1)

    @Test fun catalogRejectsForeignSourceWrongKindAndDuplicates() {
        val page = VodPage(listOf(movie), PageCursor("next"))
        assertSame(page, VodPagePolicy.catalog("a", MediaKind.MOVIE, page))
        assertThrows(IllegalArgumentException::class.java) {
            VodPagePolicy.catalog("b", MediaKind.MOVIE, page)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VodPagePolicy.catalog("a", MediaKind.SERIES, page)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VodPagePolicy.catalog("a", MediaKind.MOVIE, VodPage(listOf(movie, movie)))
        }
    }

    @Test fun episodeAndDetailsCannotTargetAnotherItem() {
        val page = VodPage(listOf(episode))
        assertSame(page, VodPagePolicy.episodes(series, 1, page))
        assertThrows(IllegalArgumentException::class.java) { VodPagePolicy.episodes(series, 2, page) }
        assertThrows(IllegalArgumentException::class.java) { VodPagePolicy.episodes(series.copy(mediaId = "other"), 1, page) }
        assertThrows(IllegalArgumentException::class.java) { VodPagePolicy.details(series, episode) }
    }
}
