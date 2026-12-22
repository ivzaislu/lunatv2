package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

/** Equivalence tests for the Phase 3 hot-path optimizations (3.1 CatalogQueryPolicy.channels,
 * 3.2 GuidePolicy.cells). Each test pins the optimized implementation against a local
 * reference that reproduces the pre-optimization algorithm verbatim, plus the edge cases
 * from the spec (zero rows, untouched branches). Pure JVM logic — no coroutines needed. */
class HotPathEquivalenceTest {

    // ---- 3.1: CatalogQueryPolicy.channels SOURCE-branch filter ----

    /** Pre-optimization SOURCE branch, verbatim (commit 94c069ca~1). */
    private fun legacyChannelsSource(rows: List<PlaylistListing>, query: String): List<PlaylistListing> {
        val text = CatalogQueryPolicy.normalize(query)
        if (text.isEmpty()) return rows
        return rows.filter { CatalogQueryPolicy.normalize(it.title).contains(text) || it.number?.let { n -> CatalogQueryPolicy.normalize(n).contains(text) } == true }
    }

    private fun row(ordinal: Int, title: String, number: String?) = PlaylistListing(
        PlaylistRef("s", "g", ordinal, "key$ordinal"), title, number, "group")

    @Test fun channelsSourceFilterMatchesLegacyOnMixedRows() {
        val rows = listOf(
            row(0, "  НОВОСТИ ", "100"),
            row(1, "Other", "20"),
            row(2, "alpha", null),
            row(3, "ZEBRA", "30"),
            row(4, "no match here", "40"))
        for (query in listOf("", "   ", "новости", "100", "20", "ALPHA", "zebra", "zzz", "40")) {
            assertEquals("query='$query'",
                legacyChannelsSource(rows, query),
                CatalogQueryPolicy.channels(rows, CatalogQuery(query, CatalogOrder.SOURCE)))
        }
    }

    @Test fun channelsSourceZeroRowsAndEmptyQueryFastPath() {
        val empty = emptyList<PlaylistListing>()
        assertSame(empty, CatalogQueryPolicy.channels(empty, CatalogQuery()))
        // Identity is only guaranteed by the empty-query fast path; a non-empty query
        // always goes through filter, which allocates a new (empty) list even for zero
        // rows. Equality — not identity — is the correct contract here.
        assertEquals(empty, CatalogQueryPolicy.channels(empty, CatalogQuery("x")))
        val rows = listOf(row(0, "A", "1"))
        // Empty/blank query returns the identical list instance (fast path preserved).
        assertSame(rows, CatalogQueryPolicy.channels(rows, CatalogQuery("  ")))
        assertEquals(emptyList<PlaylistListing>(),
            CatalogQueryPolicy.channels(rows, CatalogQuery("zzz", CatalogOrder.SOURCE)))
    }

    @Test fun channelsTitleOrdersUnchangedByOptimization() {
        // The optimization only touched the SOURCE branch; TITLE_ASC/TITLE_DESC must
        // still filter on title-or-number and sort by normalized title, ties stable.
        val rows = listOf(
            row(0, " Zebra ", "100"),
            row(1, "alpha", "20"),
            row(2, " ALPHA ", "30"))
        assertEquals(listOf(1, 2, 0),
            CatalogQueryPolicy.channels(rows, CatalogQuery(order = CatalogOrder.TITLE_ASC)).map { it.ref.ordinal })
        assertEquals(listOf(0, 1, 2),
            CatalogQueryPolicy.channels(rows, CatalogQuery(order = CatalogOrder.TITLE_DESC)).map { it.ref.ordinal })
        assertEquals(listOf(0),
            CatalogQueryPolicy.channels(rows, CatalogQuery("100", CatalogOrder.TITLE_ASC)).map { it.ref.ordinal })
    }

    // ---- 3.2: GuidePolicy.cells single-scan window selection ----

    private val key = GuideChannelKey("source", "channel")
    private fun p(id: String, start: Long, end: Long) = GuideProgramme(key, id, start, end, id)

    /** Pre-optimization cells(), verbatim (commit 39ca8d0c~1). */
    private fun legacyCells(window: GuideWindow, schedule: GuideSchedule?): List<GuideCell> {
        val result = mutableListOf<GuideCell>()
        var cursor = window.startMs
        val programmes = schedule?.programmes.orEmpty().sortedWith(
            compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id }).distinctBy { it.id }
        for (programme in programmes) {
            val end = minOf(programme.endMs, window.endMs)
            val start = maxOf(programme.startMs, cursor)
            if (end <= start) continue
            if (start > cursor) result.add(GuideCell(cursor, start, null))
            result.add(GuideCell(start, end, programme))
            cursor = end
            if (cursor >= window.endMs) break
        }
        if (cursor < window.endMs) result.add(GuideCell(cursor, window.endMs, null))
        return result
    }

    @Test fun cellsMatchesLegacyOnOverlapsDuplicatesAndOutOfWindow() {
        val window = GuideWindow(10, 60)
        val schedules = listOf(
            // Duplicate IDs with different payloads: the earliest-starting winner must
            // be the same object the legacy distinctBy keeps.
            GuideSchedule(key, listOf(p("a", 0, 20), p("b", 15, 30), p("c", 40, 100))),
            GuideSchedule(key, listOf(p("a", 5, 25), p("a", 0, 20), p("a", 12, 18))),
            // Regression: a duplicate ID whose winner ends at/before the cursor must
            // not let a later duplicate leak into the output (found by differential
            // testing against the legacy algorithm).
            GuideSchedule(key, listOf(p("b", 35, 65), p("a", 29, 85), p("b", 10, 65), p("c", 81, 135), p("a", 12, 37))),
            GuideSchedule(key, listOf(p("b", 16, 59), p("a", 98, 107), p("a", 112, 149), p("c", 104, 109), p("b", 97, 132), p("c", 93, 125), p("a", 10, 16))),
            // Same startMs: smaller endMs wins, then id.
            GuideSchedule(key, listOf(p("x", 20, 50), p("x", 20, 40), p("y", 20, 45))),
            // Entirely before / after the window.
            GuideSchedule(key, listOf(p("past", 0, 5), p("future", 70, 90))),
            GuideSchedule(key, listOf(p("past", 0, 5), p("inside", 30, 40), p("future", 70, 90))),
            // Touching boundaries: end == cursor and start == window.endMs are skipped.
            GuideSchedule(key, listOf(p("edge", 0, 10), p("mid", 10, 60), p("edge2", 60, 80))),
            // Unsorted input (the scan must not depend on input order).
            GuideSchedule(key, listOf(p("c", 40, 100), p("b", 15, 30), p("a", 0, 20))),
            // Zero rows.
            GuideSchedule(key, emptyList()))
        for (schedule in schedules) {
            assertEquals(legacyCells(window, schedule), GuidePolicy.cells(window, schedule))
        }
        // Missing schedule (null) — zero-row edge case.
        assertEquals(legacyCells(window, null), GuidePolicy.cells(window, null))
    }

    @Test fun cellsZeroRowsAndNullScheduleProduceSingleGapCell() {
        val window = GuideWindow(100, 200)
        assertEquals(listOf(GuideCell(100, 200, null)), GuidePolicy.cells(window, null))
        assertEquals(listOf(GuideCell(100, 200, null)),
            GuidePolicy.cells(window, GuideSchedule(key, emptyList())))
    }

    @Test fun cellsMatchesLegacyOnRandomizedSchedules() {
        // Deterministic pseudo-random differential test (no dependency needed):
        // exercises duplicate IDs, out-of-window programmes, boundary touches and
        // shuffled input order against the legacy algorithm.
        var seed = 0x5EEDL
        fun next(bound: Int): Int {
            seed = (seed * 6364136223846793005L + 1442695040888963407L) and 0x7FFF_FFFF_FFFF_FFFFL
            return ((seed ushr 33).toInt() % bound + bound) % bound
        }
        val ids = listOf("a", "b", "c", "d")
        repeat(500) {
            val count = next(9)
            val programmes = ArrayList<GuideProgramme>(count)
            repeat(count) {
                val start = next(121).toLong()
                programmes.add(p(ids[next(4)], start, start + next(60) + 1))
            }
            programmes.shuffle()
            val startMs = next(101).toLong()
            val window = GuideWindow(startMs, startMs + next(100) + 1)
            val schedule = GuideSchedule(key, programmes)
            assertEquals("window=$window programmes=$programmes",
                legacyCells(window, schedule), GuidePolicy.cells(window, schedule))
        }
    }

    @Test fun cellsDeterministicAcrossShuffledInputs() {
        // The scan must not depend on input order: every permutation of the same
        // schedule must produce identical cells (and match the legacy algorithm).
        val window = GuideWindow(0, 100)
        val base = listOf(p("a", 0, 30), p("b", 20, 50), p("c", 45, 70), p("d", 60, 120))
        val permutations = listOf(
            base, base.reversed(),
            listOf(base[2], base[0], base[3], base[1]),
            listOf(base[1], base[3], base[0], base[2]))
        val expected = GuidePolicy.cells(window, GuideSchedule(key, base))
        for (order in permutations) {
            assertEquals(GuidePolicy.cells(window, GuideSchedule(key, order)), expected)
        }
        // And the shared result equals the legacy algorithm on the canonical order.
        assertEquals(legacyCells(window, GuideSchedule(key, base)), expected)
    }
}