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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.tv.material3.Text
import app.lunatv.core.PlaybackKind
import app.lunatv.core.AppearancePreferences
import app.lunatv.core.PlaylistRef
import app.lunatv.player.ui.components.LiveLogo
import app.lunatv.player.ui.guide.GuideNowNextBlock
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackState
import app.lunatv.player.playback.PlaybackInfo
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay
import java.util.Date

internal enum class OsdIcon { PLAY, PAUSE, BACKWARD, FORWARD, STOP, PICTURE, INFO, AUDIO, SUBTITLE, QUALITY, CHANNELS, GUIDE, FAVORITE, RECONNECT, SETTINGS }
internal class OsdItem(val id: String, val title: String, val detail: String?, val icon: OsdIcon, val action: () -> Unit)

@Composable
internal fun OsdInfo(state: OsdInfoState, info: PlaybackInfo? = null, compact: Boolean = false, appearance: AppearancePreferences = AppearancePreferences(), liveRef: PlaylistRef? = null, largeLiveInfo: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        val logoModifier = Modifier.size(if (compact) 44.dp else 58.dp)
        if (liveRef != null && appearance.showChannelLogos) {
            LiveLogo(liveRef, logoModifier) { OsdGlyph(OsdIcon.PLAY, C.Accent, Modifier.size(30.dp)) }
        } else if (liveRef == null) {
            Box(logoModifier.background(C.Surface, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                OsdGlyph(OsdIcon.PLAY, C.Accent, Modifier.size(30.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The enlarged live INFO overlay needs no playlist-name row.
            if (!largeLiveInfo) Text(info?.sourceName?.takeIf { it.isNotBlank() }?.take(120) ?: stringResource(if (state.kind == PlaybackKind.LIVE) R.string.nav_tv else R.string.nav_movies), color = C.Secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(listOfNotNull(info?.number?.takeIf { appearance.showChannelNumbers && it.isNotBlank() }?.take(12),
                    info?.title?.takeIf { it.isNotBlank() }?.take(160) ?: stringResource(
                        if (info == null) R.string.test_playback else R.string.catalog_channel_title)).joinToString("  "),
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (state.kind == PlaybackKind.ARCHIVE) C.Accent else C.Text, fontSize = if (liveRef != null) (if (largeLiveInfo) 28.sp else 24.sp) else if (compact) 20.sp else 23.sp,
                    fontWeight = if (liveRef != null) FontWeight.Bold else FontWeight.SemiBold)
                if (appearance.showOsdTechnical) {
                    val configuration = LocalConfiguration.current
                    val badges = remember(state.height, state.frameRate, state.audioCodec, configuration) {
                        listOfNotNull(
                            state.height.takeIf { it > 0 }?.let { if (it >= 2160) "4K" else it.toString() + "p" },
                            state.frameRate?.let { "%.2f fps".format(it).replace(Regex("([.,])00 fps$"), " fps") },
                            state.audioCodec?.substringAfter('/')
                        )
                    }
                    badges.forEach { badge ->
                        Text(badge, modifier = Modifier.background(C.Raised, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp), color = C.Secondary, fontSize = 12.sp)
                    }
                }
            }
            if (liveRef != null && state.kind == PlaybackKind.LIVE) GuideNowNextBlock(liveRef, compact = true, largeText = largeLiveInfo)
        }
        if (appearance.showOsdClock) OsdClock()
    }
}

/** Local, minute-aligned clock; no clock ticks in the OSD header or button tree. */
@Composable
private fun OsdClock() {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val clock by produceState(
        initialValue = android.text.format.DateFormat.getTimeFormat(context).format(Date()),
        context, configuration) {
        while (true) {
            val now = System.currentTimeMillis()
            value = android.text.format.DateFormat.getTimeFormat(context).format(Date(now))
            delay(60_000L - Math.floorMod(now, 60_000L))
        }
    }
    Text(clock, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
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

/** OSD dimensions use the same reference TV canvas (960 dp wide) at different display densities. */
@Composable
internal fun OsdCanvas(opacity: Int, modifier: Modifier = Modifier, vod: Boolean = false, raisedInfo: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val scaled = remember(widthPx, density.fontScale) {
            Density((widthPx / 960f).coerceAtLeast(0.5f), density.fontScale)
        }
        val backdrop = remember(opacity, vod) {
            val color = Color.Black.copy(alpha = opacity / 100f)
            if (vod) Modifier.background(color) else Modifier.background(
                Brush.verticalGradient(0f to Color.Transparent, 1f to color))
        }
        CompositionLocalProvider(LocalDensity provides scaled) {
            Column(Modifier.fillMaxWidth()
                .then(backdrop)
                .padding(start = 24.dp, end = 24.dp, top = if (vod) 16.dp else 40.dp, bottom = if (raisedInfo) 32.dp else 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
internal fun OsdCards(items: List<OsdItem>, first: FocusRequester, lastId: String?, onFocus: (String) -> Unit) {
    val index = items.indexOfFirst { it.id == lastId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    val shape = RoundedCornerShape(5.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = 92.dp
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(6.dp), modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(items, key = { _, item -> item.id }) { i, item ->
                Surface(
                    onClick = item.action,
                    modifier = Modifier.width(width).height(64.dp)
                        .then(if (i == index) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus(item.id) }.lunaFocusFrame(shape).testTag("osd_" + item.id),
                    shape = ClickableSurfaceDefaults.shape(shape),
                    colors = ClickableSurfaceDefaults.colors(containerColor = C.Raised.copy(alpha = 0.85f),
                        contentColor = C.Text, focusedContainerColor = C.Focus, focusedContentColor = C.Text,
                        pressedContainerColor = C.Focus),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                ) {
                    Column(Modifier.fillMaxSize().padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                        OsdGlyph(item.icon, C.Text, Modifier.size(22.dp))
                        Text(item.title, color = C.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        item.detail?.let { Text(it, color = C.Secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
            OsdIcon.CHANNELS, OsdIcon.GUIDE -> {
                for (i in 0..2) {
                    val y = h * (.22f + .28f * i)
                    drawLine(color, Offset(w*.1f,y),Offset(w*.9f,y),w*.07f)
                }
                if (icon == OsdIcon.GUIDE) drawLine(color,Offset(w*.42f,h*.12f),Offset(w*.42f,h*.9f),w*.07f)
            }
            OsdIcon.FAVORITE -> {
                val p = Path()
                for (i in 0..9) {
                    val angle = -Math.PI/2 + i*Math.PI/5
                    val radius = w * if (i%2 == 0) .45f else .20f
                    val x = w/2 + (kotlin.math.cos(angle)*radius).toFloat()
                    val y = h/2 + (kotlin.math.sin(angle)*radius).toFloat()
                    if (i==0) p.moveTo(x,y) else p.lineTo(x,y)
                }
                p.close(); drawPath(p,color,style=Stroke(w*.06f))
            }
            OsdIcon.RECONNECT -> {
                drawArc(color,-65f,300f,false,Offset(w*.16f,h*.16f),Size(w*.68f,h*.68f),style=Stroke(w*.09f))
                triangle(w*.66f,h*.05f,w*.27f,h*.34f,true)
            }
            OsdIcon.SETTINGS -> {
                drawCircle(color,w*.32f,style=Stroke(w*.12f))
                for(i in 0..7) {
                    val angle = i*Math.PI/4
                    fun point(r:Float) = Offset(w/2+(kotlin.math.cos(angle)*r).toFloat(),h/2+(kotlin.math.sin(angle)*r).toFloat())
                    drawLine(color,point(w*.32f),point(w*.46f),w*.09f)
                }
            }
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
            OsdIcon.AUDIO -> {
                val p = Path().apply {
                    moveTo(w*.12f,h*.38f); lineTo(w*.32f,h*.38f); lineTo(w*.58f,h*.14f)
                    lineTo(w*.58f,h*.86f); lineTo(w*.32f,h*.62f); lineTo(w*.12f,h*.62f); close()
                }
                drawPath(p,color)
                drawArc(color,-55f,110f,false,Offset(w*.25f,h*.1f),Size(w*.65f,h*.8f),style=Stroke(w*.07f))
            }
            OsdIcon.SUBTITLE -> {
                drawRect(color, Offset(w*.08f,h*.2f),Size(w*.84f,h*.6f),style=Stroke(w*.07f))
                for (y in listOf(.51f,.66f)) {
                    drawLine(color,Offset(w*.18f,h*y),Offset(w*.44f,h*y),w*.06f)
                    drawLine(color,Offset(w*.56f,h*y),Offset(w*.82f,h*y),w*.06f)
                }
            }
            OsdIcon.QUALITY -> {
                drawRect(color,Offset(w*.1f,h*.15f),Size(w*.8f,h*.7f),style=Stroke(w*.07f))
                drawLine(color,Offset(w*.22f,h*.65f),Offset(w*.5f,h*.38f),w*.08f)
                drawLine(color,Offset(w*.5f,h*.38f),Offset(w*.78f,h*.65f),w*.08f)
            }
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

@Composable
internal fun VodActions(items: List<OsdItem>, first: FocusRequester, lastId: String?, onFocus: (String) -> Unit) {
    val index = items.indexOfFirst { it.id == lastId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    val shape = RoundedCornerShape(10.dp)
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(4.dp), modifier = Modifier.fillMaxWidth()) {
        itemsIndexed(items, key = { _, item -> item.id }) { i, item ->
            Surface(onClick = item.action, modifier = Modifier.height(44.dp)
                .then(if (i == index) Modifier.focusRequester(first) else Modifier)
                .onFocusChanged { if (it.isFocused) onFocus(item.id) }.lunaFocusFrame(shape).testTag("vod_" + item.id),
                shape = ClickableSurfaceDefaults.shape(shape),
                colors = ClickableSurfaceDefaults.colors(containerColor = C.Surface,
                    focusedContainerColor = C.Focus, contentColor = C.Text, focusedContentColor = C.Text,
                    pressedContainerColor = C.Focus),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
                Box(Modifier.fillMaxHeight().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(item.title, fontSize = 14.sp, color = C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
