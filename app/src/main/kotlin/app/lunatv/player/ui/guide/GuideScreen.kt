package app.lunatv.player.ui.guide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.GuideCacheStatus
import app.lunatv.player.data.XmltvGuideRepository
import app.lunatv.player.ui.components.LiveLogo
import app.lunatv.player.ui.components.contextPress
import app.lunatv.player.ui.components.returnFocus
import app.lunatv.player.ui.theme.lunaFrame
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import app.lunatv.player.ui.components.LiveLogoLookahead

internal fun halfHourStart(now: Long): Long = GuideTimeline.halfHourStart(now)

/** Bound retained UI rows to the new page while replacing freshly read rows. */
internal fun mergeVisibleGuideSchedules(old: List<GuideSchedule>, fresh: List<GuideSchedule>,
                                       refs: List<PlaylistRef>): List<GuideSchedule> {
    val byKey = (old + fresh).associateBy { it.channel }
    return refs.mapNotNull { byKey[GuideChannelKey(it.sourceId, it.stableId)] }
}

internal data class GuideCursor(val rowId: String, val rowIndex: Int, val anchorMs: Long)
private data class GuideRowRead(val window: GuideWindow, val schedule: GuideSchedule?, val complete: Boolean)
private data class GuideHeader(val rowId: String, val read: GuideRowRead)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun GuideScreen(channels: List<PlaylistListing>, initialId: String?, onClose: () -> Unit,
                         onWatch: (PlaylistListing) -> Unit, repository: XmltvGuideRepository,
                         embedded: Boolean = false, showNumbers: Boolean = true, showLogos: Boolean = true,
                         isFavorite: (PlaylistListing) -> Boolean = { false },
                         onChannelFocus: (PlaylistListing?) -> Unit = {},
                         onContext: ((PlaylistListing, FocusRequester) -> Unit)? = null,
                         preview: (@Composable () -> Unit)? = null,
                         sourceLabel: String = "", returnToNow: Int = 0, refreshRequest: Int = 0,
                         onGroups: (() -> Unit)? = null, videoOverlay: Boolean = false,
                         onArchive: ((PlaylistListing, GuideProgramme) -> Unit)? = null, initialArchiveMs: Long? = null,
                         onBookmarkContext: ((PlaylistListing, GuideProgramme?, FocusRequester) -> Unit)? = null) {
    if (channels.isEmpty()) return
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = System.currentTimeMillis()
            while (true) { delay(30_000); now = System.currentTimeMillis() }
        }
    }
    val startIndex = remember(channels, initialId) {
        if (initialId == null) 0 else channels.indexOfFirst { it.ref.stableId == initialId }.coerceAtLeast(0)
    }
    val startRow = channels[startIndex].ref.stableId
    val opening = remember(repository, startRow, initialArchiveMs, embedded) {
        val original = GuideTimeline(halfHourStart(now))
        val anchor = initialArchiveMs?.takeIf { !embedded && it in 0L..now }
        if (anchor == null) original to now
        else original.openAt(startRow, anchor, halfHourStart(anchor))
    }
    val timelineState = remember(opening) { mutableStateOf(opening.first) }
    var timeline by timelineState
    val liveStart = halfHourStart(now)
    val defaultStart = if (embedded) liveStart else timeline.initialStartMs
    val baseWindow = remember(defaultStart) { GuideWindow(defaultStart, defaultStart + GuideTimeline.WINDOW_MS) }
    fun windowFor(rowId: String): GuideWindow =
        if (embedded) timeline.liveWindow(rowId, liveStart) else timeline.window(rowId)
    fun visibleWindow(window: GuideWindow): GuideWindow =
        if (embedded) timeline.visibleWindow(window, now) else window
    // The cursor carries its actual position in this filtered/ordered list, not the provider ordinal.
    val initial = remember(startRow, startIndex, opening) { GuideCursor(startRow, startIndex, opening.second) }
    val cursorState = remember(repository, initial) { mutableStateOf(initial) }
    var cursor by cursorState
    val pendingState = remember(repository, initial) { mutableStateOf<GuideCursor?>(initial) }
    var pending by pendingState
    var archiveNoticeFor by remember(repository, initial) { mutableStateOf<GuideCursor?>(null) }
    var header by remember(repository) { mutableStateOf<GuideHeader?>(null) }
    val selectedWindow = windowFor(cursor.rowId)
    val selectedVisibleWindow = visibleWindow(selectedWindow)
    val selectedRow = channels.getOrNull(cursor.rowIndex)?.takeIf { it.ref.stableId == cursor.rowId }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
    val batchStart by remember(list) { derivedStateOf { (list.firstVisibleItemIndex / 25) * 25 } }
    val windowRefs = remember(channels, batchStart) {
        val from = batchStart.coerceIn(0, channels.size)
        channels.subList(from, minOf(channels.size, from + 50)).map { it.ref }
    }
    LiveLogoLookahead(channels, list, showLogos)
    val feeds by graph.settings.activeGuideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val mappings by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val cacheRevision by repository.cacheRevision.collectAsStateWithLifecycle()
    val cacheStatus by repository.status.collectAsStateWithLifecycle()
    var cached by remember(repository, baseWindow, feeds, mappings) { mutableStateOf<List<GuideSchedule>?>(null) }
    var cacheReadComplete by remember(repository, windowRefs, baseWindow, feeds, mappings, cacheRevision) { mutableStateOf(false) }
    var loadFailed by remember(repository, feeds, refreshRequest) { mutableStateOf(false) }
    var refreshing by remember(repository) { mutableStateOf(false) }
    val loading = !cacheReadComplete || refreshing
    var handledRefresh by remember(repository) { mutableIntStateOf(refreshRequest) }
    var handledReset by remember(repository) { mutableIntStateOf(returnToNow) }

    LaunchedEffect(repository, windowRefs, baseWindow, feeds, mappings, cacheRevision) {
        try {
            val result = repository.cachedVisibleSchedules(windowRefs, list.firstVisibleItemIndex - batchStart,
                baseWindow) { visible ->
                // Keep overlapping rows during a page change; a partial result
                // must not blank rows that already have a compatible schedule.
                cached = mergeVisibleGuideSchedules(cached.orEmpty(), visible, windowRefs)
            }
            if (repository.cacheRevision.value == cacheRevision) cached = result
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadFailed = true }
        finally { cacheReadComplete = true }
    }
    // Opening the guide, scrolling, or a cache publication is not a request
    // to download XMLTV. The application scheduler owns automatic refresh.
    LaunchedEffect(repository, refreshRequest) {
        if (handledRefresh == refreshRequest) return@LaunchedEffect
        handledRefresh = refreshRequest
        refreshing = true
        try {
            repository.requestRefresh()
            repository.refreshXmltvForRefs(windowRefs, baseWindow)
            loadFailed = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadFailed = true }
        finally { refreshing = false }
    }
    val schedules = remember(cached) { cached.orEmpty().associateBy { it.channel } }
    LaunchedEffect(cached, embedded) {
        if (embedded) graph.startup.epg(cached.orEmpty().count { it.programmes.isNotEmpty() })
    }
    val archiveIds = if (!embedded && cacheReadComplete)
        rememberArchiveIndicators(graph.catalogReader, windowRefs, cached.orEmpty(), now, cacheRevision)
        else emptyMap()

    var guideHasFocus by remember { mutableStateOf(false) }
    fun target(rowIndex: Int, anchorMs: Long, moveFocus: Boolean = true) {
        val rowId = channels.getOrNull(rowIndex)?.ref?.stableId ?: return
        val w = visibleWindow(windowFor(rowId))
        val next = GuideCursor(rowId, rowIndex, anchorMs.coerceIn(w.startMs, w.endMs - 1))
        if (cursor != next) archiveNoticeFor = null
        cursor = next
        pending = next.takeIf { moveFocus }
    }
    LaunchedEffect(returnToNow, repository) {
        if (handledReset != returnToNow) {
            handledReset = returnToNow
            timeline = timeline.at(cursor.rowId, halfHourStart(now))
            target(cursor.rowIndex, now, moveFocus = !guideHasFocus)
        }
    }
    LaunchedEffect(pending?.rowId, pending?.rowIndex) {
        val index = pending?.rowIndex ?: return@LaunchedEffect
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    BackHandler(enabled = !embedded) { onClose() }

    // TV reading distance: keep the preview/header and time windows unchanged,
    // but give the channel and programme grid more room and larger typography.
    val channelWidth = if (embedded) 192.dp else 168.dp
    val rowHeight = if (embedded) 44.dp else 48.dp
    val inlineDetails = videoOverlay && !embedded
    val detailsHeight = rowHeight * 2 + 4.dp
    val expandedHeightPx = with(LocalDensity.current) { (rowHeight + detailsHeight + 4.dp).roundToPx() }
    // Wait for the selected item to be measured with its detail panel. Only
    // scroll the amount needed to reveal it, never on a description change.
    LaunchedEffect(inlineDetails, cursor.rowId, expandedHeightPx, list) {
        if (inlineDetails) {
            val rowIndex = cursor.rowIndex
            val delta = snapshotFlow {
                val info = list.layoutInfo
                val item = info.visibleItemsInfo.firstOrNull { it.index == rowIndex && it.size >= expandedHeightPx - 2 }
                item?.let {
                    val available = info.viewportEndOffset - info.viewportStartOffset
                    when {
                        it.size > available -> 0
                        it.offset < info.viewportStartOffset -> it.offset - info.viewportStartOffset
                        it.offset + it.size > info.viewportEndOffset -> it.offset + it.size - info.viewportEndOffset
                        else -> 0
                    }
                }
            }.filterNotNull().first()
            if (delta != 0) list.scrollBy(delta.toFloat())
        }
    }
    val channelFontSize = 14.sp
    val programmeFontSize = 13.sp
    val rulerFontSize = 13.sp
    // Only the player guide uses translucent containers. Never fade the text,
    // focus outline or logos with a parent alpha modifier.
    val secondary = if (videoOverlay) C.Text else C.Secondary
    val channelBase = if (videoOverlay) C.Surface.copy(alpha = .36f) else C.Surface
    val channelSelected = if (videoOverlay) C.Focus.copy(alpha = .75f) else C.Focus
    val programmeBase = if (videoOverlay) C.Surface.copy(alpha = .32f) else C.Surface
    val programmeLive = if (videoOverlay) C.Raised.copy(alpha = .50f) else C.Raised
    val formatter = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val dateFormatter = remember { DateFormat.getDateInstance(DateFormat.SHORT) }
    val time = { value: Long -> formatter.format(Date(value)) }
    val date = { value: Long -> dateFormatter.format(Date(value)) }
    // The full-screen inline description uses its own row cells, not a second
    // header computation. Other layouts keep the existing header semantics.
    val selectedRead = if (inlineDetails) null else
        header?.takeIf { it.rowId == cursor.rowId && it.read.window == selectedWindow }?.read
            ?: if (selectedWindow == baseWindow) {
                val schedule = selectedRow?.let { schedules[GuideChannelKey.live(it)] }
                GuideRowRead(baseWindow, schedule, cacheReadComplete)
            } else null
    val headerCells = if (!inlineDetails) remember(selectedVisibleWindow, selectedRead?.schedule) {
        selectedRead?.schedule?.let { GuidePolicy.cells(selectedVisibleWindow, it) }.orEmpty()
    } else emptyList()
    val display = headerCells.getOrNull(GuideTimeline.focusIndex(headerCells, cursor.anchorMs))?.programme
    val selectedArchiveIds = if (!inlineDetails && !embedded && selectedRow != null) {
        val key = GuideChannelKey.live(selectedRow)
        if (canReuseBatchArchiveIndicators(selectedRow.ref, windowRefs, selectedWindow, baseWindow,
                selectedRead?.schedule, schedules[key], cacheReadComplete))
            archiveIds[key].orEmpty()
        else rememberArchiveIndicators(graph.catalogReader, listOf(selectedRow.ref),
            listOfNotNull(selectedRead?.schedule), now, cacheRevision)[key].orEmpty()
    } else selectedRow?.let { archiveIds[GuideChannelKey.live(it)] }.orEmpty()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val navigationOpen = app.lunatv.player.ui.components.LocalLeftDrawer.current?.level != null
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = GuidePreferences())

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!inlineDetails) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (preview != null) Box(Modifier.weight(0.34f).aspectRatio(16f / 9f)) { preview() }
            Column(Modifier.weight(if (preview != null) 0.66f else 1f).heightIn(min = 70.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(display?.title ?: selectedRow?.title.orEmpty(),
                        color = if (display == null && guideHasFocus && windowFocused) C.Accent else C.Text,
                        fontSize = if (display == null) 19.sp else 18.sp,
                        fontWeight = if (display == null) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (selectedRow != null && isFavorite(selectedRow)) Text("★", color = C.Accent, fontSize = 16.sp)
                }
                Text(buildAnnotatedString {
                    val range = display?.let { time(it.startMs) + " – " + time(it.endMs) }
                    if (range != null) append(range)
                    if (display != null && selectedRow != null) {
                        if (length > 0) append("  ·  ")
                        withStyle(SpanStyle(color = if (guideHasFocus && windowFocused) C.Accent else C.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)) {
                            append(selectedRow.title)
                        }
                    }
                    if (sourceLabel.isNotBlank()) {
                        if (length > 0) append("  ·  ")
                        append(sourceLabel)
                    }
                }, color = secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (display != null) {
                    if (prefs.showProgress && now in display.startMs until display.endMs) {
                        val fraction = ((now - display.startMs).toDouble() / (display.endMs - display.startMs)).toFloat().coerceIn(0f,1f)
                        Box(Modifier.fillMaxWidth().height(3.dp).background(C.Divider)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(C.Accent))
                        }
                    }
                    display.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = secondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    if (!embedded && display.id in selectedArchiveIds && display.endMs <= now)
                        Text("↶ " + stringResource(R.string.guide_archive_available), color = C.Accent, fontSize = 11.sp)
                    if (archiveNoticeFor == cursor && display.endMs <= now) {
                        val message = if (onArchive == null || selectedRow == null) R.string.guide_archive_pending
                        else archiveDiagnosticMessage(graph.catalogReader, selectedRow.ref, display, now, cacheRevision)
                        Text(stringResource(message), color = secondary, fontSize = 11.sp)
                    }
                } else if (selectedRead?.complete == true && !loading)
                    Text(stringResource(R.string.guide_no_data), color = secondary, fontSize = 12.sp)
            }
        }
        val statusText = when {
            cacheStatus == GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
            cacheStatus == GuideCacheStatus.STALE || loadFailed && cached != null -> R.string.guide_stale
            loading && cached != null && cacheStatus == GuideCacheStatus.UPDATING -> R.string.guide_refreshing_cache
            loading && cached == null -> R.string.ui_loading
            loadFailed -> R.string.ui_load_failed
            else -> null
        }
        if (!inlineDetails) statusText?.let { Text(stringResource(it), color = secondary, fontSize = 11.sp, maxLines = 1) }

        // This is the ruler of the focused row, not a shared scroll position.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(date(selectedVisibleWindow.startMs) + " · " + time(selectedVisibleWindow.startMs),
                color = secondary, modifier = Modifier.width(channelWidth), fontSize = rulerFontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.weight(1f)) {
                var tick = selectedVisibleWindow.startMs
                while (tick < selectedVisibleWindow.endMs) {
                    val next = minOf(selectedVisibleWindow.endMs,
                        selectedWindow.startMs + ((tick - selectedWindow.startMs) / GuideTimeline.HALF_HOUR + 1) * GuideTimeline.HALF_HOUR)
                    Text(time(tick), color = secondary,
                        modifier = Modifier.weight((next - tick).toFloat() / selectedVisibleWindow.durationMs),
                        fontSize = rulerFontSize, maxLines = 1)
                    tick = next
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().onFocusChanged {
            guideHasFocus = it.hasFocus
            if (!it.hasFocus) onChannelFocus(null)
        }.focusGroup(), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(channels, key = { _, row -> row.ref.stableId }) { rowIndex, row ->
                val rowId = row.ref.stableId
                val channel = GuideChannelKey.live(row)
                val rowWindow by remember(timelineState, rowId, embedded, liveStart) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        val value = timelineState.value
                        if (embedded) value.liveWindow(rowId, liveStart) else value.window(rowId)
                    }
                }
                val shownWindow = visibleWindow(rowWindow)
                val shifted = rowWindow != baseWindow
                val manual = mappings[rowId]
                var shiftedRead by remember(repository, row.ref, rowWindow, feeds, manual, cacheRevision) {
                    mutableStateOf(GuideRowRead(rowWindow, null, false))
                }
                if (shifted) LaunchedEffect(repository, rowId, rowWindow, feeds, manual, cacheRevision) {
                    shiftedRead = try { GuideRowRead(rowWindow, repository.cachedSchedulesForRefs(listOf(row.ref), rowWindow)?.singleOrNull(), true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { GuideRowRead(rowWindow, null, true) }
                }
                var nativeRead by remember(repository, row.ref, rowWindow, feeds, manual, cacheRevision) {
                    mutableStateOf<GuideRowRead?>(null)
                }
                var nativeRefresh by remember(repository, row.ref) { mutableIntStateOf(refreshRequest) }
                val localReadComplete = if (shifted) shiftedRead.complete else cacheReadComplete
                val localSchedule = if (shifted) shiftedRead.schedule else schedules[channel]
                val inPage = shifted || rowIndex in batchStart until batchStart + windowRefs.size
                LaunchedEffect(repository, row.ref, rowWindow, feeds, manual, refreshRequest, cacheRevision,
                    localReadComplete, localSchedule, inPage) {
                    // The common page/shifted read already includes local native
                    // schedules. Never re-read the same row just because it is composed.
                    if (inPage && !localReadComplete) return@LaunchedEffect
                    val force = nativeRefresh != refreshRequest
                    if (!force && (localSchedule != null || nativeRead != null)) return@LaunchedEffect
                    try {
                        if (!inPage && !force) {
                            repository.nativeCached(row.ref, rowWindow)?.let {
                                nativeRead = GuideRowRead(rowWindow, it, true)
                                return@LaunchedEffect
                            }
                        }
                        delay(200)
                        nativeRefresh = refreshRequest
                        repository.nativeOnDemand(row.ref, rowWindow, force)?.let {
                            nativeRead = GuideRowRead(rowWindow, it, true)
                        }
                    } catch (e: CancellationException) { throw e }
                      catch (_: Exception) { /* Keep a compatible previous row if available. */ }
                }
                val read = nativeRead ?: if (shifted) shiftedRead else GuideRowRead(rowWindow, schedules[channel], cacheReadComplete)
                val rowArchiveIds = if (!embedded && (shifted || nativeRead != null))
                    rememberArchiveIndicators(graph.catalogReader, listOf(row.ref),
                        listOfNotNull(read.schedule), now, cacheRevision)[channel].orEmpty()
                    else archiveIds[channel].orEmpty()
                val cells = remember(shownWindow, read.schedule) { GuidePolicy.cells(shownWindow, read.schedule) }
                // One stable focus target per channel, independent of programme data.
                val node = remember(row.ref) { FocusRequester() }
                val hasCellFocusState = remember(row.ref) { mutableStateOf(false) }
                var hasCellFocus by hasCellFocusState
                val isSelected by remember(cursorState, rowId) {
                    derivedStateOf(structuralEqualityPolicy()) { cursorState.value.rowId == rowId }
                }
                val request by remember(pendingState, rowId) {
                    derivedStateOf(structuralEqualityPolicy()) { pendingState.value?.takeIf { it.rowId == rowId } }
                }
                val selectedCell = remember(cursorState, rowId, cells) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        guideSelectedCell(cursorState.value, rowId, cells)
                    }
                }
                fun focusRow() {
                    val awaiting = pending
                    if (awaiting != null && awaiting.rowId != rowId) return
                    if (cursor.rowId != rowId) {
                        val anchor = now.coerceIn(shownWindow.startMs, shownWindow.endMs - 1)
                        archiveNoticeFor = null
                        cursor = GuideCursor(rowId, rowIndex, anchor)
                    }
                    if (awaiting?.rowId == rowId) pending = null
                    onChannelFocus(row)
                }
                fun chooseCell(index: Int) {
                    val cell = cells.getOrNull(index) ?: return
                    val entry = cell.programme
                    if (cursor.rowId != rowId || cursor.anchorMs !in cell.startMs until cell.endMs)
                        target(rowIndex, cell.startMs + cell.durationMs / 2, moveFocus = !hasCellFocus)
                    when {
                        now in cell.startMs until cell.endMs -> onWatch(row)
                        entry != null && entry.endMs <= now && entry.id in rowArchiveIds && onArchive != null -> onArchive(row, entry)
                        !embedded && entry != null && entry.endMs <= now -> archiveNoticeFor = cursor
                        else -> Unit
                    }
                }
                val choose = { chooseCell(GuideTimeline.focusIndex(cells, cursor.anchorMs)) }
                if (!inlineDetails && isSelected) LaunchedEffect(rowId, read) {
                    if (cursorState.value.rowId == rowId) header = GuideHeader(rowId, read)
                }
                LaunchedEffect(request, windowFocused, navigationOpen) {
                    if (request != null && windowFocused && !navigationOpen) {
                        withFrameNanos {}
                        repeat(6) {
                            if (pending != request) return@LaunchedEffect
                            if (!hasCellFocus) runCatching { node.requestFocus() }
                            if (hasCellFocus) {
                                if (pending == request) pending = null
                                return@LaunchedEffect
                            }
                            withFrameNanos {}
                        }
                    }
                }

                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth().then(if (isSelected) Modifier.border(
                    width = 1.5.dp, color = C.Accent, shape = RoundedCornerShape(5.dp)) else Modifier),
                    verticalAlignment = Alignment.CenterVertically) {
                    // Plain layout: no Button, clickable or focus target in the channel column.
                    Row(Modifier.width(channelWidth).height(rowHeight)
                        .background(if (isSelected) channelSelected else channelBase, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp)
                        .testTag("channel_label_" + rowId),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showNumbers) Text(row.number?.takeIf { it.isNotBlank() } ?: (row.ref.ordinal + 1).toString(),
                            color = secondary, fontSize = 12.sp, maxLines = 1)
                        if (showLogos) LiveLogo(row.ref, Modifier.size(36.dp, 30.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) },
                                color = if (hasCellFocus && windowFocused) C.Accent else C.Text,
                                fontSize = channelFontSize, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (shifted) Text(date(rowWindow.startMs) + " " + time(rowWindow.startMs),
                                color = secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isFavorite(row)) Text("★", color = C.Accent, fontSize = 12.sp)
                    }
                    Row(Modifier.weight(1f).focusRequester(node)
                         .focusProperties {
                             left = FocusRequester.Cancel
                             right = FocusRequester.Cancel
                         }
                         .returnFocus()
                         .onFocusChanged {
                             hasCellFocus = it.isFocused
                             if (it.isFocused) focusRow()
                         }
                         .contextPress(choose) {
                             val programme = cells.getOrNull(GuideTimeline.focusIndex(cells, cursor.anchorMs))?.programme
                             when {
                                 onBookmarkContext != null -> onBookmarkContext(row, programme, node)
                                 onContext != null -> onContext(row, node)
                                 else -> choose()
                             }
                         }
                         .testTag("guide_row_" + rowId)
                         .onPreviewKeyEvent { event ->
                             val direction = when (event.key) {
                                 Key.DirectionLeft -> -1
                                 Key.DirectionRight -> 1
                                 else -> 0
                             }
                             val vertical = when (event.key) {
                                 Key.DirectionUp -> -1
                                 Key.DirectionDown -> 1
                                 else -> 0
                             }
                             val nextRow = channels.getOrNull(rowIndex + vertical)
                             if (direction == 0 && (vertical == 0 || nextRow == null)) return@onPreviewKeyEvent false
                             if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                                 if (pending?.rowId?.let { it != rowId } == true) return@onPreviewKeyEvent true
                                 if (direction != 0) {
                                     val index = GuideTimeline.focusIndex(cells, cursor.anchorMs)
                                     val adjacent = cells.getOrNull(index + direction)
                                     if (adjacent != null) {
                                         target(rowIndex, adjacent.startMs + adjacent.durationMs / 2, moveFocus = false)
                                     } else if (embedded && direction < 0 && rowWindow.startMs == baseWindow.startMs) {
                                         pending = null
                                         onGroups?.invoke()
                                     } else {
                                         val next = if (embedded) timeline.livePage(rowId, direction, liveStart)
                                             else timeline.page(rowId, direction)
                                         if (next != timeline) {
                                             timeline = next
                                             val w = visibleWindow(windowFor(rowId))
                                             target(rowIndex, if (direction > 0) w.startMs else w.endMs - 1, moveFocus = false)
                                         }
                                     }
                                 } else if (nextRow != null) {
                                     val nextWindow = visibleWindow(windowFor(nextRow.ref.stableId))
                                     val offset = (cursor.anchorMs - shownWindow.startMs).coerceIn(0, shownWindow.durationMs - 1)
                                     target(rowIndex + vertical, nextWindow.startMs + offset)
                                 }
                             }
                             true
                         }.focusable().drawWithContent {
                             drawContent()
                             if (now in shownWindow.startMs until shownWindow.endMs) {
                                 val x = size.width * ((now - shownWindow.startMs).toDouble() / shownWindow.durationMs).toFloat()
                                 drawLine(C.Accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                             }
                         }) {
                         cells.forEachIndexed { index, cell ->
                             val entry = cell.programme
                             val live = now in cell.startMs until cell.endMs
                             val archived = entry != null && entry.endMs <= now && entry.id in rowArchiveIds
                             GuideProgrammeCell(
                                 modifier = Modifier.weight(cell.durationMs.toFloat() / shownWindow.durationMs),
                                 rowId = rowId, index = index, rowHeight = rowHeight,
                                 selectedCell = selectedCell, hasCellFocus = hasCellFocusState,
                                 windowFocused = windowFocused, live = live, archived = archived,
                                 programmeBase = programmeBase, programmeLive = programmeLive,
                                 title = entry?.title ?: if (!read.complete) "…" else stringResource(R.string.guide_no_information),
                                 fontSize = programmeFontSize,
                                 onSelect = {
                                     target(rowIndex, cell.startMs + cell.durationMs / 2, moveFocus = !hasCellFocus)
                                     chooseCell(index)
                                 }
                             )
                         }
                     }
                 }
                if (inlineDetails && isSelected) {
                    // Use the focused row's actual cells rather than an asynchronous
                    // header snapshot; loading/empty descriptions keep the same height.
                    val entry = cells.getOrNull(selectedCell.value)?.programme
                    val notice = if (archiveNoticeFor == cursor && entry != null && entry.endMs <= now) {
                        if (onArchive == null) R.string.guide_archive_pending
                        else archiveDiagnosticMessage(graph.catalogReader, row.ref, entry, now, cacheRevision)
                    } else if (entry != null && entry.endMs <= now && entry.id in rowArchiveIds)
                        R.string.guide_archive_available else statusText
                    Column(Modifier.fillMaxWidth().height(detailsHeight)
                        .clipToBounds()
                        .background(C.Background.copy(alpha = .88f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("guide_inline_details"),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(entry?.title ?: row.title, color = C.Text, fontSize = 16.sp,
                                lineHeight = 19.sp, fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (entry != null) Text(time(entry.startMs) + " – " + time(entry.endMs),
                                color = C.Text, fontSize = 12.sp, maxLines = 1)
                        }
                        if (prefs.showProgress && entry != null && now in entry.startMs until entry.endMs) {
                            val fraction = ((now - entry.startMs).toDouble() / (entry.endMs - entry.startMs))
                                .toFloat().coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth().height(3.dp).background(C.Divider)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(C.Accent))
                            }
                        } else Spacer(Modifier.height(3.dp))
                        Text(entry?.description?.takeIf { it.isNotBlank() }
                            ?: stringResource(if (read.complete) R.string.guide_no_information else R.string.ui_loading),
                            color = C.Text, fontSize = 13.sp, lineHeight = 16.sp,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (notice != null) Text(stringResource(notice), color = C.Text,
                            fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                }
            }
        }
    }
}

/** Each cell observes only its own highlight; moving horizontally does not
 * invalidate every programme cell solely because the cursor changed. */
@Composable
private fun GuideProgrammeCell(modifier: Modifier, rowId: String, index: Int,
                               rowHeight: androidx.compose.ui.unit.Dp,
                               selectedCell: State<Int>, hasCellFocus: State<Boolean>,
                               windowFocused: Boolean, live: Boolean, archived: Boolean,
                               programmeBase: androidx.compose.ui.graphics.Color,
                               programmeLive: androidx.compose.ui.graphics.Color,
                               title: String, fontSize: androidx.compose.ui.unit.TextUnit,
                               onSelect: () -> Unit) {
    val highlighted by remember(selectedCell, hasCellFocus, index, windowFocused) {
        derivedStateOf(structuralEqualityPolicy()) {
            selectedCell.value == index && hasCellFocus.value && windowFocused
        }
    }
    val tap by rememberUpdatedState(onSelect)
    Row(modifier.height(rowHeight).padding(horizontal = 1.dp)
        .background(if (highlighted) C.Focus else if (live) programmeLive else programmeBase, D.ButtonShape)
        .lunaFrame(D.ButtonShape, highlighted)
        .testTag("programme_" + rowId + "_" + index)
        .semantics {
            selected = highlighted
            onClick { tap(); true }
        }
        .pointerInput(rowId, index) { detectTapGestures { tap() } }
        .padding(3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (archived) Text("↶", color = C.Accent, fontSize = 14.sp,
            modifier = Modifier.padding(end = 3.dp))
        Text(title, color = C.Text, fontSize = fontSize, lineHeight = 16.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
