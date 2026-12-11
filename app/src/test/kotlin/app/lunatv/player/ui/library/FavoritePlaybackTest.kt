package app.lunatv.player.ui.library

import app.lunatv.core.*
import app.lunatv.player.data.LibraryEntry
import org.junit.Assert.*
import org.junit.Test

class FavoritePlaybackTest {
    @Test fun recentSeriesEpisodeUsesExactParentAndSource() {
        val key = LibraryKey("source", MediaKind.SERIES, "series")
        fun episode(source: String, id: String, parent: String?, at: Long) =
            LibraryEntry(LibraryItem(LibraryKey(source, MediaKind.EPISODE, id), id,
                parentSeriesId = parent, season = 1, episode = 2), null, at, WatchProgress(30_000L, 120_000L))
        val expected = episode("source", "two", "series", 20)
        assertEquals(expected, latestSeriesEpisode(key, listOf(episode("source", "one", "series", 10),
            expected, episode("other", "three", "series", 30), episode("source", "four", "series-other", 40))))
        assertNull(latestSeriesEpisode(key.copy(kind = MediaKind.MOVIE), listOf(expected)))
    }
}
