package app.lunatv.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lunatv.player.R
import app.lunatv.core.ArchiveSeekPolicy
import app.lunatv.core.GuideProgramme
import java.text.DateFormat
import java.util.Date
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.playback.PlaybackSession
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import app.lunatv.player.ui.theme.lunaFrame
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun PlaybackTimeline(session: PlaybackSession, target: Long?, interactive: Boolean,
                              focus: FocusRequester, programme: GuideProgramme? = null,
                              onFocused: (Boolean) -> Unit) {
    val flow = remember(session) { session.state.map { it.osdTimelineState() }.distinctUntilChanged() }
    val state by flow.collectAsStateWithLifecycle(initialValue = session.state.value.osdTimelineState())
    // Offset, position and buffer are from the same session snapshot, including
    // server-side archive seeks. No fast counters read by the OSD parent.
    val archiveOffsetMs = state.archiveOffsetMs
    val serverSeek = programme != null && state.archiveServerSeek
    val serverSeekStepMs = state.archiveServerSeekStepMs
    val mediaDuration = state.durationMs?.takeIf { it > 0 }
    val duration = programme?.let(ArchiveSeekPolicy::duration) ?: mediaDuration ?: return
    val dateTime = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val clock = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val positionKnown = programme == null || (!state.dynamicWindow && mediaDuration != null)
    if (programme != null) {
        Text(dateTime.format(Date(programme.startMs)) + " – " + dateTime.format(Date(programme.endMs)),
            color = C.Secondary, fontSize = 12.sp)
        if (!positionKnown && !serverSeek) {
            Text(stringResource(R.string.archive_position_unknown), color = C.Secondary, fontSize = 12.sp)
            return
        }
    } else if (!state.seekable) return
    val segmentStart = if (programme != null) archiveOffsetMs.coerceIn(0L, duration) else 0L
    val available = segmentStart + minOf(duration - segmentStart, mediaDuration ?: (duration - segmentStart))
    val actualMs = if (positionKnown) segmentStart + state.positionMs.coerceIn(0L, available - segmentStart) else segmentStart
    val targetLimit = if (programme != null && serverSeek) maxOf(ArchiveSeekPolicy.serverLimit(programme, serverSeekStepMs), if (state.seekable && positionKnown) available else 0L) else available
    val position = target?.coerceIn(0L, targetLimit) ?: actualMs
    val fraction = (position.toDouble() / duration).toFloat()
    val actual = (actualMs.toDouble() / duration).toFloat()
    val buffered = ((actualMs + state.bufferedMs.coerceIn(0, available - actualMs)).toDouble() / duration).toFloat()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(if (programme == null) timelineTime(position) else clock.format(Date(ArchiveSeekPolicy.timestamp(programme, position))),
                color = if (target != null) C.Accent else C.Text, fontSize = 14.sp)
            if (programme != null && (positionKnown || target != null)) Text(timelineTime(position), color = C.Secondary, fontSize = 10.sp)
            else if (programme != null) Text(stringResource(R.string.archive_requested_start), color = C.Secondary, fontSize = 10.sp)
        }
        val input = if (interactive) Modifier.focusRequester(focus).onFocusChanged {
            focused = it.isFocused
            onFocused(it.isFocused)
        }.focusable() else Modifier
        Box(Modifier.weight(1f).height(36.dp).then(input)
            .lunaFrame(shape, focused || target != null)
            .padding(horizontal = 12.dp).testTag("seek_line"), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                val y = size.height / 2f
                val radius = 5.dp.toPx()
                val left = radius
                val length = (size.width - 2 * radius).coerceAtLeast(0f)
                fun line(end: Float, color: androidx.compose.ui.graphics.Color) {
                    drawLine(color, Offset(left,y), Offset(left+length*end,y), 4.dp.toPx(), StrokeCap.Round)
                }
                line(1f, C.Raised)
                if (positionKnown) {
                    line(buffered, C.Secondary.copy(alpha = 0.55f))
                    line(actual, C.Accent)
                    if (target != null) drawCircle(C.Text.copy(alpha = 0.8f), 3.dp.toPx(), Offset(left+length*actual,y))
                }
                drawCircle(if (target != null) C.Text else C.Accent, if (focused || target != null) radius else 3.dp.toPx(), Offset(left+length*fraction,y))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (programme == null) timelineTime(duration) else clock.format(Date(programme.endMs)),
                color = C.Secondary, fontSize = 14.sp)
            if (positionKnown || target != null) Text(stringResource(R.string.osd_remaining, timelineTime(duration - position)), color = C.Secondary, fontSize = 10.sp)
        }
    }
    if (programme != null) {
        if (serverSeek && !positionKnown) Text(stringResource(R.string.archive_position_unknown), color = C.Secondary, fontSize = 11.sp)
        else if (!serverSeek && !state.seekable) Text(stringResource(R.string.archive_seek_unavailable), color = C.Secondary, fontSize = 11.sp)
        else if (!serverSeek && available < duration) Text(stringResource(R.string.archive_seek_until,
            clock.format(Date(ArchiveSeekPolicy.timestamp(programme, available)))), color = C.Secondary, fontSize = 11.sp)
    }
}

private fun timelineTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}
