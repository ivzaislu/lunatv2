package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class WeightedVodCacheTest {
    @Test fun lruWeightExpiryAndOversizedReplacement() {
        var now = 0L
        val cache = WeightedVodCache<String, String>(3, 10L, 100L, { it.length.toLong() }, { now })
        cache.put("a", "1234")
        cache.put("b", "5678")
        assertEquals("1234", cache.get("a"))
        cache.put("c", "xyz")
        assertNull(cache.get("b"))
        assertEquals("1234", cache.get("a"))
        assertEquals("xyz", cache.get("c"))
        cache.put("a", "12345678901")
        assertNull(cache.get("a"))
        now = 100L
        assertNull(cache.get("c"))
        cache.put("d", "ok")
        cache.clear()
        assertNull(cache.get("d"))
    }
}
