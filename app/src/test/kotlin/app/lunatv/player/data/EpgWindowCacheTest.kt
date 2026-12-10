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

    @Test fun overlappingWindowReadsOnlyUncoveredIntervalsAndMergesBoundaryProgrammes() {
        val cache = EpgWindowCache()
        val key = EpgWindowCache.Key("source", "generation", "id", 100, 300)
        fun row(start: Long, end: Long, id: String) =
            EpgProgrammeRow("source", "generation", "id", start, id, end, id, null)
        val a = row(90, 150, "a")
        val b = row(150, 280, "b")
        val c = row(280, 350, "c")
        val d = row(350, 450, "d")
        cache.put(key, listOf(a, b, c))
        val moved = key.copy(from = 200, to = 400)
        val plan = cache.plan(moved)
        assertEquals(listOf(EpgWindowCache.Range(300, 400)), plan.missing)
        assertEquals(listOf("b", "c"), plan.rows.map { it.programmeId })
        val merged = cache.merge(moved, listOf(plan.rows, listOf(c, d)))
        assertEquals(listOf("b", "c", "d"), merged.map { it.programmeId })
        cache.put(moved, merged)
        assertEquals(listOf("a", "b", "c", "d"), cache.get(key.copy(to = 400))!!.map { it.programmeId })
        assertEquals(listOf("b", "c"), cache.get(key.copy(from = 200))!!.map { it.programmeId })
        assertNull(cache.get(key.copy(generation = "new")))
    }

    @Test fun emptyCoverageAndDayWindowAreReusableButCappedRowsAreNotCoverage() {
        val cache = EpgWindowCache()
        val key = EpgWindowCache.Key("source", "generation", "id", 0, 25 * 3600000L)
        cache.put(key, emptyList())
        assertEquals(emptyList<EpgProgrammeRow>(), cache.get(key.copy(from = 100, to = 200)))
        val dense = key.copy(channel = "dense", to = 1000)
        val rows = (0 until 512).map {
            EpgProgrammeRow("source", "generation", "dense", it.toLong(), "$it", it + 1L, "show", null)
        }
        cache.put(dense, rows)
        assertEquals(rows, cache.get(dense))
        assertEquals(listOf(EpgWindowCache.Range(600, 900)), cache.plan(dense.copy(from = 600, to = 900)).missing)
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
        val long = key.copy(to = 27 * 3600000L)
        cache.put(long, emptyList())
        assertNull(cache.get(long))
        assertTrue(cache.stats().bytes <= 512L)
    }
}
