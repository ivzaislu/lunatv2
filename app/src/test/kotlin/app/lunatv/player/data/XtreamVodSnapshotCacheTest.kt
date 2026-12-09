package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XtreamVodSnapshotCacheTest {
    private fun rows(source: String, category: String, count: Int) = (1..count).map {
        VodItem(VodKey(source, MediaKind.MOVIE, it.toString()), "Film $it", categoryId = category)
    }

    @Test fun categoryPagesReuseSnapshotAndChangedOrderRejectsOldCursor() = runBlocking {
        val cache = XtreamVodSnapshotCache()
        val key = XtreamVodSnapshotCache.Key("a", "rev", MediaKind.MOVIE, "7")
        var requests = 0
        var items = rows("a", "7", 101)
        suspend fun page(cursor: PageCursor? = null) = cache.page(key, VodQuery(), cursor, {}) {
            requests++; items
        }
        val first = page()
        assertEquals(50, first.items.size)
        assertEquals(101L, first.total)
        assertEquals("51", page(first.next).items.first().key.mediaId)
        assertEquals(1, requests)
        val other = key.copy(sourceId = "b", category = "8")
        cache.page(other, VodQuery(), null, {}) { rows("b", "8", 10) }
        assertNull(cache.listed(first.items.first().key, "rev"))
        items = items.reversed()
        val reason = try { page(first.next); error("Expected stale cursor") }
            catch (e: ProviderException) { e.reason }
        assertEquals(ProviderFailure.INCOMPLETE, reason)
        assertEquals(2, requests)
    }

    @Test fun exactScopeAndInvalidationRejectWrongCategory() = runBlocking {
        val cache = XtreamVodSnapshotCache()
        val key = XtreamVodSnapshotCache.Key("a", "rev", MediaKind.MOVIE, "7")
        val first = cache.page(key, VodQuery(), null, {}) { rows("a", "7", 60) }
        cache.invalidate("a")
        assertNull(cache.listed(first.items.first().key, "rev"))
        try {
            cache.page(key, VodQuery(), null, {}) { rows("a", "8", 1) }
            fail("Expected wrong category")
        } catch (_: IllegalArgumentException) { }
    }
}
