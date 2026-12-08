package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class GuideTimelineTest {
    private val start = 1_796_730_000_000L

    @Test fun archiveOpeningRestoresSelectedRowWithoutMovingOtherRows() {
        val original = GuideTimeline(start)
        val anchor = start - 3 * GuideTimeline.WINDOW_MS + 1000L
        val (timeline, focus) = original.openAt("a", anchor, anchor - 1000L)
        assertEquals(anchor, focus)
        assertEquals(anchor - 1000L, timeline.window("a").startMs)
        assertEquals(original.window("b"), timeline.window("b"))
        val (bounded, boundedFocus) = original.openAt("a", start - 10 * GuideTimeline.RANGE_MS,
            start - 10 * GuideTimeline.RANGE_MS)
        assertEquals(start - GuideTimeline.RANGE_MS, boundedFocus)
        assertEquals(bounded.window("a").startMs, boundedFocus)
    }

    @Test fun changingOneChannelNeverMovesAnother() {
        val original = GuideTimeline(start)
        val a = original.page("a", -1)
        assertEquals(start - GuideTimeline.WINDOW_MS, a.window("a").startMs)
        assertEquals(original.window("b"), a.window("b"))
        val b = a.page("b", 1)
        assertEquals(a.window("a"), b.window("a"))
        assertEquals(start + GuideTimeline.WINDOW_MS, b.window("b").startMs)
        assertEquals(original.window("a"), b.reset("a").window("a"))
        assertEquals(b.window("b"), b.reset("a").window("b"))
    }

    @Test fun windowsCrossMidnightAndRemainBoundedInBothDirections() {
        var timeline = GuideTimeline(start)
        repeat(100) { timeline = timeline.page("a", -1) }
        assertEquals(start - GuideTimeline.RANGE_MS, timeline.window("a").startMs)
        assertEquals(timeline, timeline.page("a", -1))
        repeat(200) { timeline = timeline.page("a", 1) }
        assertEquals(start + GuideTimeline.RANGE_MS, timeline.window("a").startMs)
        assertEquals(timeline, timeline.page("a", 1))
        assertEquals(GuideTimeline.WINDOW_MS, timeline.window("a").durationMs)
        assertEquals(start, timeline.window("b").startMs)
    }

    @Test fun focusAnchorsToRealCellAfterLoadingPlaceholder() {
        val key = GuideChannelKey("source", "a")
        val window = GuideWindow(100, 400)
        val cells = GuidePolicy.cells(window, GuideSchedule(key, listOf(
            GuideProgramme(key, "first", 100, 200, "First"),
            GuideProgramme(key, "second", 200, 400, "Second")
        )))
        assertEquals(0, GuideTimeline.focusIndex(GuidePolicy.cells(window, null), 399))
        assertEquals(1, GuideTimeline.focusIndex(cells, 399))
        assertEquals(0, GuideTimeline.focusIndex(cells, 100))
        assertEquals(1, GuideTimeline.focusIndex(cells, 200))
    }
    @Test fun liveBrowserClipsPastAndNeverPagesBeforeCurrentTime() {
        val live = start + GuideTimeline.HALF_HOUR
        val now = live + 900_000L
        val old = GuideTimeline(start).page("a", -1)
        val window = old.liveWindow("a", live)
        assertEquals(live, window.startMs)
        val shown = old.visibleWindow(window, now)
        assertEquals(now, shown.startMs)
        assertEquals(window.endMs, shown.endMs)
        val key = GuideChannelKey("source", "a")
        val past = GuideProgramme(key, "past", live, now, "Past")
        val current = GuideProgramme(key, "current", now, now + 600_000L, "Live")
        val cells = GuidePolicy.cells(shown, GuideSchedule(key, listOf(past, current)))
        assertEquals("current", cells.first().programme?.id)
        assertTrue(cells.none { it.programme?.id == "past" })
        val next = old.livePage("a", 1, live)
        assertEquals(live + GuideTimeline.WINDOW_MS, next.liveWindow("a", live).startMs)
        assertEquals(live, next.livePage("a", -1, live).liveWindow("a", live).startMs)
        assertEquals(live, old.livePage("a", -1, live).liveWindow("a", live).startMs)
        assertEquals(old.window("b"), next.window("b"))
        // The separate archive guide still exposes the past viewport.
        assertEquals(start - GuideTimeline.WINDOW_MS, old.window("a").startMs)
    }
}
