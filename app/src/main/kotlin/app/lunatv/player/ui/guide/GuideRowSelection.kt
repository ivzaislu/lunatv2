package app.lunatv.player.ui.guide

import app.lunatv.core.GuideCell
import app.lunatv.core.GuideTimeline
import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideProgramme

internal fun guideSelectedCell(cursor: GuideCursor, rowId: String, cells: List<GuideCell>): Int =
    if (cursor.rowId != rowId || cells.isEmpty()) -1 else GuideTimeline.focusIndex(cells, cursor.anchorMs)

/** Use the exact highlighted programme, never a current-programme fallback
 * or a programme from another row. Gaps have no archive identity. */
internal fun guideBookmarkProgramme(cursor: GuideCursor, rowId: String, channel: GuideChannelKey,
                                    cells: List<GuideCell>): GuideProgramme? =
    cells.getOrNull(guideSelectedCell(cursor, rowId, cells))?.programme
        ?.takeIf { it.channel == channel }
