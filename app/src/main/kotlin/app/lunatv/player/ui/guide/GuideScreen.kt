package app.lunatv.player.ui.guide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.components.contextPress
import app.lunatv.player.ui.components.openMenuOnLeft
import app.lunatv.player.ui.components.returnFocus
import androidx.compose.ui.platform.testTag
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.vod.VodLoad
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.LunaApplication
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private const val HALF_HOUR = 30 * 60 * 1000L
private const val WINDOW_MS = 4 * HALF_HOUR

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
    val start = (calendar.timeInMillis + slot * HALF_HOUR).coerceAtMost(next - 1)
    return GuideWindow(start, minOf(start + WINDOW_MS, next))
}
private fun slots(now: Long, day: Int): Int {
    val first = dayWindow(now, day, 0).startMs
    val calendar = Calendar.getInstance().apply { timeInMillis = first; add(Calendar.DAY_OF_YEAR, 1) }
    return ((calendar.timeInMillis - first + HALF_HOUR - 1) / HALF_HOUR).toInt().coerceAtLeast(1)
}
private fun currentSlot(now: Long) = ((now - dayWindow(now, 0, 0).startMs) / HALF_HOUR).toInt()

@Composable
internal fun GuideScreen(channels: List<PlaylistListing>, initialId: String?, onClose: () -> Unit,
                         onWatch: (PlaylistListing) -> Unit, repository: XmltvGuideRepository,
                         embedded: Boolean = false, showNumbers: Boolean = true, showLogos: Boolean = true,
                         isFavorite: (PlaylistListing) -> Boolean = { false },
                         onChannelFocus: (PlaylistListing?) -> Unit = {},
                         onContext: ((PlaylistListing, FocusRequester) -> Unit)? = null,
                         onGroups: (() -> Unit)? = null,
                         preview: (@Composable () -> Unit)? = null,
                         actions: (@Composable RowScope.(PlaylistListing) -> Unit)? = null,
                         sourceLabel: String = "") {
    val context = LocalContext.current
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
    val real = repository
    val cacheStatus by real.status.collectAsStateWithLifecycle()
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
    val cacheRevision by real.cacheRevision.collectAsStateWithLifecycle()
    var cached by remember(real, window, feeds, mappings) {
        mutableStateOf<List<GuideSchedule>?>(null)
    }
    var cacheReadComplete by remember(real, keys, window, feeds, mappings, cacheRevision) { mutableStateOf(false) }
    var loadFailed by remember(real, window, feeds, revision) { mutableStateOf(false) }
    var loading by remember(real, window, feeds, revision) { mutableStateOf(true) }
    run {
        LaunchedEffect(real, keys, window, feeds, mappings, cacheRevision) {
            try { cached = real.cachedSchedules(keys, window) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { cached = null }
            finally { cacheReadComplete = true }
        }
        LaunchedEffect(real, window, feeds, revision) {
            try {
                // Never write cached rows from this effect: only the publication reader owns them.
                real.schedules(keys, window)
                loadFailed = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { loadFailed = true }
            finally { loading = false }
        }
    }
    val data: VodLoad<List<GuideSchedule>> = cached?.let { VodLoad.Ready(it) } ?: when {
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
    var selected by remember(channels, initialId) { mutableStateOf(channels.getOrNull(startIndex)?.ref?.stableId) }
    var programmeId by remember(window, real) { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    var pendingTimeFocus by remember(real) { mutableStateOf<String?>(null) }
    val channelWidth = if (embedded) 168.dp else 140.dp
    val rowHeight = if (embedded) 34.dp else 40.dp
    val selectedRow = channels.firstOrNull { it.ref.stableId == selected }
    val selectedSchedule = selectedRow?.let { schedules[GuideChannelKey.live(it)] }
    val programme = selectedSchedule?.programmes?.firstOrNull { it.id == programmeId }
    fun select(row: PlaylistListing, entry: GuideProgramme?) {
        selected = row.ref.stableId
        programmeId = entry?.id
        onChannelFocus(row)
    }
    LaunchedEffect(Unit) { repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect } }
    BackHandler(enabled = !embedded) { onClose() }
    val date = remember(window) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(window.startMs)) }
    val formatter = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val time = { value: Long -> formatter.format(Date(value)) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (preview != null) Box(Modifier.weight(0.34f).aspectRatio(16f / 9f)) { preview() }
            Column(Modifier.weight(if (preview != null) 0.66f else 1f).heightIn(min = 100.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val current = GuidePolicy.current(selectedSchedule, now)
                val display = programme ?: current?.takeIf { programmeId == null && now in window.startMs until window.endMs }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(display?.title ?: selectedRow?.title.orEmpty(), color = C.Text, fontSize = 18.sp,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (selectedRow != null && isFavorite(selectedRow)) Text("★", color = C.Accent, fontSize = 16.sp)
                }
                Text(listOfNotNull(display?.let { time(it.startMs) + " – " + time(it.endMs) },
                    selectedRow?.title?.takeIf { display != null }, sourceLabel.takeIf { it.isNotBlank() })
                    .joinToString("  ·  "), color = C.Secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (display != null) {
                    if (now in display.startMs until display.endMs) {
                        val fraction = ((now - display.startMs).toDouble() / (display.endMs - display.startMs)).toFloat().coerceIn(0f,1f)
                        Row(Modifier.fillMaxWidth().height(3.dp).background(C.Divider)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(C.Accent))
                        }
                    }
                    display.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = C.Secondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                } else if (cacheReadComplete && !loading && data is VodLoad.Ready)
                    Text(stringResource(R.string.guide_no_data), color = C.Secondary, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactAction("−1", stringResource(R.string.guide_previous_day), { day--; slot = 0 }, enabled = day > -7)
                    CompactAction("‹", stringResource(R.string.guide_previous_time), { moveTime(-1) }, enabled = slot > 0 || day > -7)
                    CompactAction("●", stringResource(R.string.guide_now), { day = 0; slot = currentSlot(now) })
                    CompactAction("›", stringResource(R.string.guide_next_time), { moveTime(1) }, enabled = slot + 1 < slots(now, day) || day < 7)
                    CompactAction("+1", stringResource(R.string.guide_next_day), { day++; slot = 0 }, enabled = day < 7)
                    CompactAction("↻", stringResource(R.string.guide_refresh), { real.requestRefresh(); revision++ }, enabled = !loading)
                    if (selectedRow != null) actions?.invoke(this, selectedRow)
                }
            }
        }
        val statusText = when {
            cacheStatus == GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
            cacheStatus == GuideCacheStatus.STALE || loadFailed && cached != null -> R.string.guide_stale
            loading && cached != null && cacheStatus == GuideCacheStatus.UPDATING -> R.string.guide_refreshing_cache
            data is VodLoad.Loading -> R.string.ui_loading
            data is VodLoad.Failed -> R.string.ui_load_failed
            else -> null
        }
        statusText?.let { Text(stringResource(it), color = C.Secondary, fontSize = 11.sp, maxLines = 1) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(date + " · " + time(now), color = C.Secondary, modifier = Modifier.width(channelWidth), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.weight(1f)) {
                var tick = window.startMs
                while (tick < window.endMs) {
                    val width = (minOf(tick + HALF_HOUR, window.endMs) - tick).toFloat() / window.durationMs
                    Text(time(tick), color = C.Secondary, modifier = Modifier.weight(width), fontSize = 11.sp, maxLines = 1)
                    tick += HALF_HOUR
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().onFocusChanged { if (!it.hasFocus) onChannelFocus(null) }.focusGroup(), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(channels, key = { it.ref.stableId }) { row ->
                val channel = GuideChannelKey.live(row)
                val cells = remember(window, schedules[channel]) { GuidePolicy.cells(window, schedules[channel]) }
                val contextFocus = remember(row.ref) { FocusRequester() }
                val open = { onWatch(row) }
                val channelModifier = if (onContext != null) Modifier.contextPress(open) { onContext(row, contextFocus) } else Modifier
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = open,
                        modifier = Modifier.width(channelWidth).height(rowHeight)
                            .then(if (row.ref.stableId == channels.getOrNull(startIndex)?.ref?.stableId) Modifier.focusRequester(first) else Modifier)
                            .focusRequester(contextFocus).then(channelModifier)
                            .then(if (onGroups != null) Modifier.openMenuOnLeft(onGroups) else Modifier)
                            .returnFocus().onFocusChanged {
                                if (it.isFocused) select(row, null)
                            }.testTag("channel_" + row.ref.stableId).lunaFocusFrame(), colors = lunaButtonColors(),
                        shape = ButtonDefaults.shape(shape = D.ButtonShape),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (showNumbers) Text(row.number?.takeIf { it.isNotBlank() } ?: (row.ref.ordinal + 1).toString(),
                                color = C.Secondary, fontSize = 10.sp, maxLines = 1)
                            if (showLogos) app.lunatv.player.ui.components.LiveLogo(row.ref, Modifier.size(30.dp, 24.dp))
                            Text(row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) },
                                modifier = Modifier.weight(1f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (isFavorite(row)) Text("★", color = C.Accent, fontSize = 10.sp)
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
                            val cellFocus = remember(row.ref, index) { FocusRequester() }
                            if (index == 0 && pendingTimeFocus == row.ref.stableId) LaunchedEffect(window, pendingTimeFocus) {
                                withFrameNanos {}
                                runCatching { cellFocus.requestFocus() }
                                pendingTimeFocus = null
                            }
                            val choose = { select(row, entry); if (live) onWatch(row) }
                            val cellContext = if (onContext != null) Modifier.contextPress(choose) { onContext(row, cellFocus) } else Modifier
                            Button(onClick = choose,
                                modifier = Modifier.weight(cell.durationMs.toFloat() / window.durationMs)
                                    .height(rowHeight).padding(horizontal = 1.dp).focusRequester(cellFocus).then(cellContext).returnFocus().onPreviewKeyEvent { event ->
                                        val direction = when {
                                            event.key == Key.DirectionRight && index == cells.lastIndex -> 1
                                            event.key == Key.DirectionLeft && index == 0 && !embedded -> -1
                                            else -> 0
                                        }
                                        if (direction != 0 && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                                            if (direction > 0) {
                                                if (slot + 1 < slots(now, day) || day < 7) {
                                                    pendingTimeFocus = row.ref.stableId
                                                    repeat(4) { moveTime(1) }
                                                }
                                            } else moveTime(direction)
                                        }
                                        direction != 0
                                    }.onFocusChanged {
                                        if (it.isFocused) select(row, entry)
                                    }.lunaFocusFrame(),
                                colors = lunaButtonColors(selected = live),
                                shape = ButtonDefaults.shape(shape = D.ButtonShape),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(3.dp)) {
                                Text(entry?.title ?: if (!cacheReadComplete && schedules[channel] == null) "…" else stringResource(R.string.guide_no_information), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (!embedded && selectedRow != null) TvButton(stringResource(R.string.guide_watch_live), { onWatch(selectedRow) })
    }
}
