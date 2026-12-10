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

    @Test fun smallRecentCategoriesReuseRowsAndOrderedCursorUntilExpiryOrTrim() = runBlocking {
        var time = 0L
        val cache = XtreamVodSnapshotCache(now = { time })
        val a = XtreamVodSnapshotCache.Key("a", "rev", MediaKind.MOVIE, "7")
        val b = a.copy(category = "8")
        var requests = 0
        suspend fun page(key: XtreamVodSnapshotCache.Key, query: VodQuery = VodQuery(), cursor: PageCursor? = null) =
            cache.page(key, query, cursor, {}) { requests++; rows("a", requireNotNull(key.category), 101) }
        val first = page(a)
        val sorted = page(a, VodQuery(order = VodOrder.TITLE_DESC))
        assertEquals(1, requests)
        page(b)
        val restored = page(a)
        assertSame(first.items.first(), restored.items.first())
        assertEquals(first.next?.opaque, restored.next?.opaque)
        assertEquals("51", page(a, cursor = first.next).items.first().key.mediaId)
        assertEquals(sorted.next?.opaque, page(a, VodQuery(order = VodOrder.TITLE_DESC)).next?.opaque)
        assertEquals(2, requests)
        cache.trimInactiveMemory()
        page(b)
        assertEquals(3, requests)
        time += 600_000_000_000L
        page(a)
        assertEquals(4, requests)
        cache.invalidate("a")
        page(a)
        assertEquals(5, requests)
    }

    @Test fun inactiveBudgetDoesNotKeepLargeResponsesAndDoesNotCrossSourceRevision() = runBlocking {
        val cache = XtreamVodSnapshotCache(inactiveRows = 10, inactiveWeight = 100_000)
        val a = XtreamVodSnapshotCache.Key("a", "rev", MediaKind.MOVIE, "7")
        val b = a.copy(category = "8")
        var requests = 0
        suspend fun page(key: XtreamVodSnapshotCache.Key, count: Int) =
            cache.page(key, VodQuery(), null, {}) { requests++; rows(key.sourceId, requireNotNull(key.category), count) }
        val large = page(a, 11)
        page(b, 5)
        assertNull(cache.listed(large.items.first().key.copy(mediaId = "11"), "rev"))
        page(a, 11)
        assertEquals(3, requests)
        page(b, 5)
        assertEquals(3, requests)
        page(a.copy(revision = "next"), 5)
        assertNull(cache.listed(large.items.first().key, "rev"))
        page(b, 5)
        assertEquals(5, requests)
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
