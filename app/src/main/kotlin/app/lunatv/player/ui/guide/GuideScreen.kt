package app.lunatv.player.ui.guide

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.data.XmltvGuideRepository
import app.lunatv.player.data.GuideCacheStatus
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.vod.VodLoad
import app.lunatv.player.ui.vod.loadVod
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.LunaApplication
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private const val HALF_HOUR = 30 * 60 * 1000L
private const val WINDOW_MS = 4 * HALF_HOUR

/** Explicit debug fixture, no network, archive URLs or writes. */
private class DemoGuideRepository(private val context: Context) : GuideRepository {
    override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule> =
        channels.mapIndexed { index, channel ->
            val start = window.startMs / HALF_HOUR * HALF_HOUR - (index % 3) * 10 * 60 * 1000L
            GuideSchedule(channel, (0..5).map { n ->
                val from = start + n * HALF_HOUR
                GuideProgramme(channel, "demo:$from", from, from + HALF_HOUR,
                    context.getString(R.string.guide_demo_programme, n + 1),
                    context.getString(R.string.guide_demo_description))
            })
        }
}

private fun dayWindow(now: Long, day: Int, slot: Int): GuideWindow {
    val calendar = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, day)
    }
    val next = (calendar.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
    val start = (calendar.timeInMillis + slot * WINDOW_MS).coerceAtMost(next - 1)
    return GuideWindow(start, minOf(start + WINDOW_MS, next))
}
private fun slots(now: Long, day: Int): Int {
    val first = dayWindow(now, day, 0).startMs
    val calendar = Calendar.getInstance().apply { timeInMillis = first; add(Calendar.DAY_OF_YEAR, 1) }
    return ((calendar.timeInMillis - first + WINDOW_MS - 1) / WINDOW_MS).toInt().coerceAtLeast(1)
}
private fun currentSlot(now: Long) = ((now - dayWindow(now, 0, 0).startMs) / WINDOW_MS).toInt()

@Composable
internal fun GuideScreen(channels: List<PlaylistListing>, initialId: String?, onClose: () -> Unit,
                         onWatch: (PlaylistListing) -> Unit, repository: GuideRepository? = null) {
    val context = LocalContext.current
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    var demo by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    var day by remember { mutableIntStateOf(0) }
    var slot by remember { mutableIntStateOf(currentSlot(now)) }
    var revision by remember { mutableIntStateOf(0) }
    val window = remember(day, slot, now) { dayWindow(now, day, slot) }
    fun moveTime(direction: Int) {
        if (direction < 0) {
            if (slot > 0) slot-- else if (day > -7) { day--; slot = slots(now, day) - 1 }
        } else if (slot + 1 < slots(now, day)) slot++
        else if (day < 7) { day++; slot = 0 }
    }
    val demoRepo = remember(context) { DemoGuideRepository(context) }
    val activeRepository = if (debug && demo) demoRepo else repository
    val real = activeRepository as? XmltvGuideRepository
    val cacheStatus = real?.status?.collectAsState()?.value
    val startIndex = remember(channels, initialId) { channels.indexOfFirst { it.ref.stableId == initialId }.coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
    val batchStart by remember(list) { derivedStateOf { (list.firstVisibleItemIndex / 25) * 25 } }
    val keys = remember(channels, batchStart) {
        val from = batchStart.coerceIn(0, channels.size)
        channels.subList(from, minOf(channels.size, from + 50)).map(GuideChannelKey::live)
    }
    // Cached rows and network refresh are independent effects. Publication never clears
    // an already visible compatible window while the replacement is being read.
    val graph = (context.applicationContext as LunaApplication).graph
    val feeds by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val mappings by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val cacheRevision = real?.cacheRevision?.collectAsState()?.value
    var cached by remember(real, keys, window, feeds, mappings) {
        mutableStateOf<List<GuideSchedule>?>(null)
    }
    var cacheReadComplete by remember(real, keys, window, feeds, mappings, cacheRevision) { mutableStateOf(false) }
    var loadFailed by remember(real, keys, window, feeds, revision) { mutableStateOf(false) }
    var loading by remember(real, keys, window, feeds, revision) { mutableStateOf(true) }
    if (real != null) {
        LaunchedEffect(real, keys, window, feeds, mappings, cacheRevision) {
            try { cached = real.cachedSchedules(keys, window) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { cached = null }
            finally { cacheReadComplete = true }
        }
        LaunchedEffect(real, keys, window, feeds, revision) {
            try {
                // Never write cached rows from this effect: only the publication reader owns them.
                real.schedules(keys, window)
                loadFailed = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { loadFailed = true }
            finally { loading = false }
        }
    }
    val data: VodLoad<List<GuideSchedule>> = if (real == null) loadVod(activeRepository, keys, window, revision) {
        GuidePolicy.validate(keys, activeRepository?.schedules(keys, window).orEmpty())
    } else cached?.let { VodLoad.Ready(it) } ?: when {
        loadFailed -> VodLoad.Failed
        loading || !cacheReadComplete -> VodLoad.Loading
        else -> VodLoad.Ready(emptyList())
    }
    val schedules = remember(data) {
        when (data) {
            is VodLoad.Ready -> data.data.associateBy { it.channel }
            else -> emptyMap()
        }
    }
    var selected by remember(channels, initialId) { mutableStateOf(initialId ?: channels.firstOrNull()?.ref?.stableId) }
    var programme by remember(window, activeRepository, keys, feeds, mappings, cacheRevision) { mutableStateOf<GuideProgramme?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect } }
    BackHandler { onClose() }
    val date = remember(window) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(window.startMs)) }
    val time = { value: Long -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(value)) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("−1", { day--; slot = 0 }, enabled = day > -7)
            Text(date, color = C.Text, fontSize = 14.sp)
            TvButton("+1", { day++; slot = 0 }, enabled = day < 7)
            TvButton(stringResource(R.string.guide_now), { day = 0; slot = currentSlot(now) }, Modifier.focusRequester(first))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("‹", { moveTime(-1) }, enabled = slot > 0 || day > -7)
            Text(time(window.startMs) + " – " + time(window.endMs), color = C.Text, fontSize = 14.sp)
            TvButton("›", { moveTime(1) }, enabled = slot + 1 < slots(now, day) || day < 7)
            if (real != null) TvButton(stringResource(R.string.guide_refresh),
                { real.requestRefresh(); revision++ }, enabled = !loading && data !is VodLoad.Loading)
            if (debug) TvButton(stringResource(if (demo) R.string.ui_demo_close else R.string.ui_demo_open),
                { demo = !demo }, selected = demo)
        }
        if (demo) Text(stringResource(R.string.guide_demo_banner), color = C.Accent, fontSize = 12.sp)
        if (activeRepository == null) Text(stringResource(R.string.ui_guide_pending), color = C.Secondary, fontSize = 12.sp)
        if (real != null && loading && cached != null)
            Text(stringResource(R.string.guide_refreshing_cache), color = C.Secondary, fontSize = 12.sp)
        if (cacheStatus == GuideCacheStatus.STALE || loadFailed && cached != null)
            Text(stringResource(R.string.guide_stale), color = C.Secondary, fontSize = 12.sp)
        if (cacheStatus == GuideCacheStatus.NO_SOURCE)
            Text(stringResource(R.string.guide_no_source), color = C.Secondary, fontSize = 12.sp)
        when (data) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 12.sp)
                TvButton(stringResource(R.string.catalog_reload), { revision++ })
            }
            is VodLoad.Ready -> if (activeRepository != null && schedules.values.all { it.programmes.isEmpty() })
                Text(stringResource(R.string.guide_no_data), color = C.Secondary, fontSize = 12.sp)
        }
        val row = channels.firstOrNull { it.ref.stableId == selected }
        val schedule = row?.let { schedules[GuideChannelKey.live(it)] }
        val inCurrentWindow = now >= window.startMs && now < window.endMs
        val current = if (inCurrentWindow) GuidePolicy.current(schedule, now) else null
        val next = if (inCurrentWindow) GuidePolicy.next(schedule, now) else null
        Column(Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(5.dp)).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(programme?.let { time(it.startMs) + " – " + time(it.endMs) + "  " + it.title }
                ?: row?.title.orEmpty(), color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (programme == null && inCurrentWindow) {
                Text(stringResource(R.string.guide_current, current?.title ?: "—") + "  ·  " +
                    stringResource(R.string.guide_next, next?.title ?: "—"), color = C.Secondary, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                programme?.description?.let { Text(it, color = C.Secondary, fontSize = 12.sp, maxLines = 1) }
            }
            if (programme?.endMs?.let { it <= now } == true)
                Text(stringResource(R.string.guide_archive_pending), color = C.Secondary, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.nav_tv), color = C.Secondary, modifier = Modifier.width(116.dp), fontSize = 12.sp)
            Row(Modifier.weight(1f)) {
                var tick = window.startMs
                while (tick < window.endMs) {
                    val width = (minOf(tick + HALF_HOUR, window.endMs) - tick).toFloat() / window.durationMs
                    Text(time(tick), color = C.Secondary, modifier = Modifier.weight(width), fontSize = 11.sp, maxLines = 1)
                    tick += HALF_HOUR
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(channels, key = { it.ref.stableId }) { row ->
                val channel = GuideChannelKey.live(row)
                val cells = GuidePolicy.cells(window, schedules[channel])
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { selected = row.ref.stableId; programme = null },
                        modifier = Modifier.width(116.dp).height(44.dp).onFocusChanged {
                            if (it.isFocused) { selected = row.ref.stableId; programme = null }
                        }.lunaFocusFrame(), colors = lunaButtonColors(),
                        shape = ButtonDefaults.shape(shape = D.ButtonShape),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            app.lunatv.player.ui.components.LiveLogo(row.ref, Modifier.size(28.dp))
                            Text(row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) },
                                modifier = Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(Modifier.weight(1f).drawWithContent {
                        drawContent()
                        if (now >= window.startMs && now < window.endMs) {
                            val x = size.width * ((now - window.startMs).toDouble() / window.durationMs).toFloat()
                            drawLine(C.Accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                        }
                    }) {
                        cells.forEachIndexed { index, cell ->
                            val entry = cell.programme
                            val live = now >= cell.startMs && now < cell.endMs
                            Button(onClick = { selected = row.ref.stableId; programme = entry },
                                modifier = Modifier.weight(cell.durationMs.toFloat() / window.durationMs)
                                    .height(44.dp).padding(horizontal = 1.dp).onPreviewKeyEvent { event ->
                                        val direction = when {
                                            event.key == Key.DirectionRight && index == cells.lastIndex -> 1
                                            event.key == Key.DirectionLeft && index == 0 -> -1
                                            else -> 0
                                        }
                                        if (direction != 0 && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) moveTime(direction)
                                        direction != 0
                                    }.onFocusChanged {
                                        if (it.isFocused) { selected = row.ref.stableId; programme = entry }
                                    }.lunaFocusFrame(),
                                colors = lunaButtonColors(selected = live),
                                shape = ButtonDefaults.shape(shape = D.ButtonShape),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(3.dp)) {
                                Text(entry?.title ?: "—", fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (row != null) TvButton(stringResource(R.string.guide_watch_live), { onWatch(row) })
    }
}
