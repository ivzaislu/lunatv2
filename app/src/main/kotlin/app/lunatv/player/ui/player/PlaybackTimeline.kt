package app.lunatv.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.playback.PlaybackState
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun PlaybackTimeline(state: PlaybackState, target: Long?, interactive: Boolean,
                              focus: FocusRequester, onFocused: (Boolean) -> Unit) {
    val duration = state.durationMs?.takeIf { it > 0 } ?: return
    if (!state.seekable) return
    val position = (target ?: state.positionMs).coerceIn(0, duration)
    val actualMs = state.positionMs.coerceIn(0, duration)
    val fraction = (position.toDouble() / duration).toFloat()
    val actual = (actualMs.toDouble() / duration).toFloat()
    val buffered = ((actualMs + state.bufferedMs.coerceIn(0, duration - actualMs)).toDouble() / duration).toFloat()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(timelineTime(position), color = if (target != null) C.Accent else C.Text, fontSize = 14.sp)
        val input = if (interactive) Modifier.focusRequester(focus).onFocusChanged {
            focused = it.isFocused
            onFocused(it.isFocused)
        }.focusable() else Modifier
        Box(Modifier.weight(1f).height(36.dp).then(input)
            .then(if (focused || target != null) Modifier.border(2.dp, C.Accent, shape) else Modifier)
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
                line(buffered, C.Secondary.copy(alpha = 0.55f))
                line(actual, C.Accent)
                if (target != null) drawCircle(C.Text.copy(alpha = 0.8f), 3.dp.toPx(), Offset(left+length*actual,y))
                drawCircle(if (target != null) C.Text else C.Accent, if (focused || target != null) radius else 3.dp.toPx(), Offset(left+length*fraction,y))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(timelineTime(duration), color = C.Secondary, fontSize = 14.sp)
            Text(stringResource(R.string.osd_remaining, timelineTime(duration - position)), color = C.Secondary, fontSize = 10.sp)
        }
    }
}

private fun timelineTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}
