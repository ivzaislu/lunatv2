package app.lunatv.player.ui.vod

import app.lunatv.core.*
import org.junit.Assert.*
import org.junit.Test

class VodArtworkWindowTest {
    private val rows = List(100) { i -> VodItem(VodKey("source", MediaKind.MOVIE, i.toString()), "Film $i") }

    @Test fun onlyVisibleRowsAndFocusedFirstWithinBound() {
        val window = visibleVodArtworkRows(rows, (20..59).map { it to vodGridKey(rows[it].key) }, rows[58].key)
        assertEquals(32, window.size)
        assertEquals(rows[58].key, window.first().key)
        assertTrue(window.all { it.key.mediaId.toInt() in 20..59 })
        assertEquals(32, window.distinctBy { it.key }.size)
    }

    @Test fun sameMediaIdFromDifferentSourcesHasDifferentGridKey() {
        val first = rows[0]
        val second = first.copy(key = first.key.copy(sourceId = "other"))
        assertNotEquals(vodGridKey(first.key), vodGridKey(second.key))
        assertEquals(listOf(first, second), visibleVodArtworkRows(listOf(first, second),
            listOf(0 to vodGridKey(first.key), 1 to vodGridKey(second.key)), null))
    }

    @Test fun invalidStaleAndDuplicateLayoutEntriesAreIgnored() {
        val window = visibleVodArtworkRows(rows,
            listOf(-1 to "0", 2 to "wrong", 4 to vodGridKey(rows[4].key), 4 to vodGridKey(rows[4].key), 99 to vodGridKey(rows[99].key), 100 to "100"), rows[2].key)
        assertEquals(listOf(rows[4], rows[99]), window)
        assertTrue(visibleVodArtworkRows(rows, emptyList(), rows[0].key).isEmpty())
    }
}
