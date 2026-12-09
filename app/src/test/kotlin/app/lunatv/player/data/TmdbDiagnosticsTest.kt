package app.lunatv.player.data

import app.lunatv.core.TmdbEvent
import org.junit.Assert.*
import org.junit.Test

class TmdbDiagnosticsTest {
    @Test fun countsAreIsolatedBoundedAndResettable() {
        val stats = TmdbDiagnostics()
        stats.event("a", TmdbEvent.HTTP_REQUEST)
        stats.event("a", TmdbEvent.FOUND)
        stats.event("b", TmdbEvent.CACHE_HIT)
        stats.applied("a", 3, 1)
        assertEquals(1L, stats.sources.value["a"]!!.http)
        assertEquals(3L, stats.sources.value["a"]!!.fieldsApplied)
        assertEquals(1L, stats.sources.value["a"]!!.artworkFallbacks)
        assertEquals(0L, stats.sources.value["b"]!!.http)
        assertEquals(1L, stats.sources.value["b"]!!.cacheHits)
        stats.reset("a")
        assertFalse(stats.sources.value.containsKey("a"))
        repeat(150) { stats.event("source-$it", TmdbEvent.LOOKUP) }
        assertEquals(128, stats.sources.value.size)
    }
}
