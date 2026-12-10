package app.lunatv.player.ui.guide

import app.lunatv.core.GuideCell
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

    @Test fun horizontalMovementPreservesExistingBoundaryAndGapRules() {
        val cursor = GuideCursor("a", 0, 100)
        assertEquals(0, guideSelectedCell(cursor, "a", cells))
        assertEquals(1, guideSelectedCell(cursor.copy(anchorMs = 200), "a", cells))
        assertEquals(2, guideSelectedCell(cursor.copy(anchorMs = 400), "a", cells))
        assertEquals(0, guideSelectedCell(cursor.copy(anchorMs = 99), "a", cells))
    }
}
