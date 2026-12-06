package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test
class LibraryTest {
    @Test fun sourceAndKindScopeIdentity() {
        val key = LibraryKey("a", MediaKind.LIVE, "channel")
        assertNotEquals(key.digest, key.copy(sourceId = "b").digest)
        assertNotEquals(key.digest, key.copy(kind = MediaKind.MOVIE).digest)
        assertFalse(key.toString().contains("channel"))
        assertEquals(key, LibraryKey.live(PlaylistListing(PlaylistRef("a", "new", 10, "channel"), "Title", null, "g")))
    }
    @Test fun resumeOnlyForMeaningfulSeekableUnfinishedVod() {
        assertEquals(30_000L, HistoryPolicy.progress(MediaKind.MOVIE, 30_000, 120_000, true, false).resumeMs)
        assertEquals(0L, HistoryPolicy.progress(MediaKind.LIVE, 30_000, 120_000, true, false).resumeMs)
        assertEquals(0L, HistoryPolicy.progress(MediaKind.EPISODE, 30_000, 120_000, false, false).resumeMs)
        assertEquals(0L, HistoryPolicy.progress(MediaKind.MOVIE, 115_000, 120_000, true, false).resumeMs)
        assertTrue(HistoryPolicy.progress(MediaKind.EPISODE, 0, null, false, true).completed)
    }
}
