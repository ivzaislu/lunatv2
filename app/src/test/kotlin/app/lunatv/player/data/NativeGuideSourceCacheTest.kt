package app.lunatv.player.data

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NativeGuideSourceCacheTest {
    @Test fun concurrentRowsShareOneNegativeProbe() = runTest {
        var calls = 0
        val cache = NativeGuideSourceCache { _, _ ->
            calls++
            delay(10)
            false
        }
        val values = (0 until 12).map { async { cache.get("m3u", "g1") } }.awaitAll()
        assertTrue(values.none { it })
        assertEquals(1, calls)
        assertFalse(cache.get("m3u", "g1"))
        assertEquals(1, calls)
    }

    @Test fun sourceAndGenerationAreIndependentAndOldestIsEvicted() = runTest {
        var calls = 0
        val cache = NativeGuideSourceCache(limit = 2) { source, _ ->
            calls++
            source == "stalker"
        }
        assertFalse(cache.get("m3u", "g1"))
        assertTrue(cache.get("stalker", "g1"))
        assertFalse(cache.get("m3u", "g2"))
        assertEquals(3, calls)
        assertTrue(cache.get("stalker", "g1"))
        assertEquals(3, calls)
        assertFalse(cache.get("m3u", "g1"))
        assertEquals(4, calls)
    }

    @Test fun failedProbeIsNotCached() = runTest {
        var calls = 0
        val cache = NativeGuideSourceCache { _, _ ->
            if (++calls == 1) throw CatalogChanged()
            true
        }
        try {
            cache.get("source", "generation")
            fail("Expected generation failure")
        } catch (_: CatalogChanged) {}
        assertTrue(cache.get("source", "generation"))
        assertEquals(2, calls)
    }
}
