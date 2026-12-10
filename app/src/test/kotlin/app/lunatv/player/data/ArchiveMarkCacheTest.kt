package app.lunatv.player.data

import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideProgramme
import org.junit.Assert.*
import org.junit.Test

class ArchiveMarkCacheTest {
    private val programme = GuideProgramme(GuideChannelKey("source", "channel"), "record", 1000, 2000, "Record")

    @Test fun cacheReusesBothResultsAndSeparatesMetadataTimesAndRecordingIds() {
        val cache = ArchiveMarkCache(8)
        var calls = 0
        fun get(scope: String, p: GuideProgramme, value: Boolean) =
            cache.getOrCompute(scope, p) { calls++; value }
        assertTrue(get("first", programme, true))
        assertTrue(get("first", programme.copy(title = "Changed"), false))
        assertFalse(get("second", programme, false))
        assertFalse(get("second", programme, true))
        assertTrue(get("first", programme.copy(endMs = 3000), true))
        assertFalse(get("first", programme.copy(catchupId = "record-42"), false))
        assertEquals(4, calls)
    }

    @Test fun memoryClearRecomputesPreviouslyCachedResult() {
        val cache = ArchiveMarkCache(2)
        assertTrue(cache.getOrCompute("a", programme) { true })
        cache.clear()
        assertFalse(cache.getOrCompute("a", programme) { false })
    }

    @Test fun leastRecentlyUsedEntryIsEvicted() {
        val cache = ArchiveMarkCache(2)
        assertTrue(cache.getOrCompute("a", programme) { true })
        assertTrue(cache.getOrCompute("b", programme) { true })
        assertTrue(cache.getOrCompute("a", programme) { false })
        assertTrue(cache.getOrCompute("c", programme) { true })
        assertTrue(cache.getOrCompute("a", programme) { false })
        assertFalse(cache.getOrCompute("b", programme) { false })
    }
}
