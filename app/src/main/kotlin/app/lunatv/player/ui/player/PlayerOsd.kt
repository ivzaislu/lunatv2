package app.lunatv.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.core.PlaybackKind
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackState
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay
import java.util.Date

internal enum class OsdIcon { PLAY, PAUSE, BACKWARD, FORWARD, STOP, PICTURE, INFO }
internal class OsdItem(val id: String, val title: String, val detail: String?, val icon: OsdIcon, val action: () -> Unit)

@Composable
internal fun OsdInfo(state: PlaybackState) {
    val context = LocalContext.current
    val clock by produceState(initialValue = System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(1000) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(64.dp).background(C.Surface, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            OsdGlyph(OsdIcon.PLAY, C.Accent, Modifier.size(30.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (state.kind == PlaybackKind.LIVE) R.string.nav_tv else R.string.nav_movies), color = C.Secondary, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.test_playback), color = C.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                if (state.height > 0) Text(if (state.height >= 2160) "4K" else state.height.toString() + "p",
                    modifier = Modifier.background(C.Raised, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = C.Text, fontSize = 12.sp)
            }
        }
        Text(android.text.format.DateFormat.getTimeFormat(context).format(Date(clock)), color = C.Text, fontSize = 23.sp)
    }
}

@Composable
internal fun OsdProgress(state: PlaybackState) {
    val duration = state.durationMs?.takeIf { it > 0 } ?: return
    if (!state.seekable) return
    val fraction = (state.positionMs.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(osdTime(state.positionMs), color = C.Text, fontSize = 13.sp)
        Box(Modifier.weight(1f).height(5.dp).background(C.Raised, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(C.Accent, RoundedCornerShape(3.dp)))
        }
        Text(osdTime(duration), color = C.Secondary, fontSize = 13.sp)
    }
}

@Composable
internal fun OsdCards(items: List<OsdItem>, first: FocusRequester) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = ((maxWidth - 48.dp) / 7).coerceAtLeast(92.dp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                var focused by remember { mutableStateOf(false) }
                val color = if (focused) C.Background else C.Text
                Button(
                    onClick = item.action,
                    modifier = Modifier.width(width).height(86.dp)
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { focused = it.hasFocus }.testTag("osd_" + item.id),
                    colors = ButtonDefaults.colors(containerColor = C.Raised.copy(alpha = 0.94f), contentColor = C.Text,
                        focusedContainerColor = C.Accent, focusedContentColor = C.Background),
                    scale = ButtonDefaults.scale(focusedScale = 1.03f),
                    contentPadding = PaddingValues(4.dp),
                ) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        OsdGlyph(item.icon, color, Modifier.size(22.dp))
                        Text(item.title, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        item.detail?.let { Text(it, color = color.copy(alpha = 0.8f), fontSize = 10.sp, maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OsdGlyph(icon: OsdIcon, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun triangle(x: Float, y: Float, width: Float, height: Float, forward: Boolean) {
            val p = Path().apply {
                moveTo(if (forward) x else x + width, y)
                lineTo(if (forward) x + width else x, y + height / 2)
                lineTo(if (forward) x else x + width, y + height)
                close()
            }
            drawPath(p, color)
        }
        when (icon) {
            OsdIcon.PLAY -> triangle(w * 0.25f, h * 0.12f, w * 0.62f, h * 0.76f, true)
            OsdIcon.PAUSE -> {
                drawRect(color, Offset(w*0.2f,h*0.12f), Size(w*0.2f,h*0.76f))
                drawRect(color, Offset(w*0.6f,h*0.12f), Size(w*0.2f,h*0.76f))
            }
            OsdIcon.BACKWARD, OsdIcon.FORWARD -> {
                triangle(w*0.06f,h*0.2f,w*0.44f,h*0.6f,icon == OsdIcon.FORWARD)
                triangle(w*0.5f,h*0.2f,w*0.44f,h*0.6f,icon == OsdIcon.FORWARD)
            }
            OsdIcon.STOP -> drawRect(color, Offset(w*0.17f,h*0.17f), Size(w*0.66f,h*0.66f))
            OsdIcon.PICTURE -> drawRect(color, Offset(w*0.06f,h*0.18f), Size(w*0.88f,h*0.64f), style = Stroke(w*0.09f))
            OsdIcon.INFO -> {
                drawCircle(color, w*0.43f, style = Stroke(w*0.08f))
                drawCircle(color, w*0.055f, Offset(w*0.5f,h*0.3f))
                drawLine(color, Offset(w*0.5f,h*0.44f), Offset(w*0.5f,h*0.72f), w*0.09f)
            }
        }
    }
}

private fun osdTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}
