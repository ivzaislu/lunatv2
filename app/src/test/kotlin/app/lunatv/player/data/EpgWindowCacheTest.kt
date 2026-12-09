package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class EpgWindowCacheTest {
    @Test fun windowCacheIsGenerationBoundAndRetainsEmptyResults() {
        val cache = EpgWindowCache(2048)
        val key = EpgWindowCache.Key("source", "generation", "id", 100, 200)
        assertNull(cache.get(key))
        cache.put(key, emptyList())
        assertEquals(emptyList<EpgProgrammeRow>(), cache.get(key))
        assertNull(cache.get(key.copy(generation = "next")))
        assertNull(cache.get(key.copy(to = 300)))
        assertEquals(1L, cache.stats().hits)
        cache.clear()
        assertNull(cache.get(key))
        assertEquals(0L, cache.stats().bytes)
    }

    @Test fun lruAndLargeWindowAreBounded() {
        val cache = EpgWindowCache(512)
        val key = EpgWindowCache.Key("source", "generation", "id", 100, 200)
        cache.put(key, emptyList())
        cache.put(key.copy(channel = "2"), emptyList())
        assertNotNull(cache.get(key))
        cache.put(key.copy(channel = "3"), emptyList())
        assertNull(cache.get(key.copy(channel = "2")))
        assertNotNull(cache.get(key))
        val long = key.copy(to = 24 * 3600000L)
        cache.put(long, emptyList())
        assertNull(cache.get(long))
        assertTrue(cache.stats().bytes <= 512L)
    }
}
