package app.lunatv.player.ui.guide

import app.lunatv.core.GuideCell
import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideProgramme
import org.junit.Assert.*
import org.junit.Test

class GuideRowSelectionTest {
    private val cells = listOf(GuideCell(100, 200, null), GuideCell(200, 300, null), GuideCell(300, 400, null))

    @Test fun onlySelectedRowHasASelectedCell() {
        val cursor = GuideCursor("a", 0, 250)
        assertEquals(1, guideSelectedCell(cursor, "a", cells))
        assertEquals(-1, guideSelectedCell(cursor, "b", cells))
        assertEquals(-1, guideSelectedCell(cursor, "a", emptyList()))
        assertEquals(1, guideSelectedCell(cursor.copy(rowId = "b", rowIndex = 1), "b", cells))
        assertEquals(-1, guideSelectedCell(cursor.copy(rowId = "b", rowIndex = 1), "a", cells))
    }

    @Test fun bookmarkUsesSelectedProgrammeNotCurrentOrAdjacentProgramme() {
        val channel = GuideChannelKey("source", "a")
        val past = GuideProgramme(channel, "past", 100, 200, "Past")
        val current = GuideProgramme(channel, "current", 200, 300, "Current")
        val future = GuideProgramme(channel, "future", 400, 500, "Future")
        val cells = listOf(GuideCell(100, 200, past), GuideCell(200, 300, current),
            GuideCell(300, 400, null), GuideCell(400, 500, future))
        val cursor = GuideCursor("a", 0, 150)
        assertEquals(past, guideBookmarkProgramme(cursor, "a", channel, cells))
        assertEquals(current, guideBookmarkProgramme(cursor.copy(anchorMs = 250), "a", channel, cells))
        assertNull(guideBookmarkProgramme(cursor.copy(anchorMs = 350), "a", channel, cells))
        assertEquals(future, guideBookmarkProgramme(cursor.copy(anchorMs = 450), "a", channel, cells))
        assertNull(guideBookmarkProgramme(cursor, "b", channel, cells))
        assertNull(guideBookmarkProgramme(cursor, "a", channel.copy(sourceId = "other"), cells))
    }

    @Test fun horizontalMovementPreservesExistingBoundaryAndGapRules() {
        val cursor = GuideCursor("a", 0, 100)
        assertEquals(0, guideSelectedCell(cursor, "a", cells))
        assertEquals(1, guideSelectedCell(cursor.copy(anchorMs = 200), "a", cells))
        assertEquals(2, guideSelectedCell(cursor.copy(anchorMs = 400), "a", cells))
        assertEquals(0, guideSelectedCell(cursor.copy(anchorMs = 99), "a", cells))
    }
}
