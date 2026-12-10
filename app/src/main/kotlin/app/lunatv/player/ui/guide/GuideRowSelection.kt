package app.lunatv.player.ui.guide

import app.lunatv.core.GuideCell
import app.lunatv.core.GuideTimeline

internal fun guideSelectedCell(cursor: GuideCursor, rowId: String, cells: List<GuideCell>): Int =
    if (cursor.rowId != rowId || cells.isEmpty()) -1 else GuideTimeline.focusIndex(cells, cursor.anchorMs)
