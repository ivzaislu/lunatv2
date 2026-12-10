package app.lunatv.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.XmltvGuideRepository
import app.lunatv.player.ui.components.LiveLogo
import app.lunatv.player.ui.guide.rememberArchiveIndicators
import app.lunatv.player.ui.guide.archiveDiagnosticMessage
import java.text.SimpleDateFormat
import java.util.Locale
import app.lunatv.player.ui.theme.LunaColors as C
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.platform.LocalConfiguration

private enum class DayRead { LOADING, READY, NO_CACHE, FAILED }

/** One selected channel, one local calendar day. No network refresh on navigation. */
@Composable
internal fun LiveProgrammeColumns(row: PlaylistListing, repository: XmltvGuideRepository, now: Long, openedAt: Long,
                                  active: Boolean, onWatch: () -> Unit, listModifier: Modifier, detailModifier: Modifier,
                                  showLogos: Boolean = true, onArchive: ((GuideProgramme) -> Unit)? = null, initialArchiveMs: Long? = null) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val feeds by graph.settings.guideFeedConfiguration.collectAsStateWithLifecycle(initialValue = app.lunatv.player.data.GuideFeedConfiguration(emptyList()))
    val selections by graph.settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = emptyMap())
    val versions by graph.liveLogoVersions.collectAsStateWithLifecycle()
    val overrides by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val revision by repository.cacheRevision.collectAsStateWithLifecycle()
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = GuidePreferences())
    val key = GuideChannelKey.live(row)
    val openingAnchor = remember(row.ref, openedAt, initialArchiveMs) {
        initialArchiveMs?.takeIf { it in 0L..openedAt } ?: openedAt
    }
    var day by remember(row.ref, openingAnchor) { mutableIntStateOf(GuideDayWindow.offsetFor(openedAt, openingAnchor)) }
    val window = remember(openedAt, day) { GuideDayWindow.at(openedAt, day) }
    val anchorState = remember(row.ref, openedAt, openingAnchor) {
        mutableLongStateOf(openingAnchor.coerceIn(window.startMs, window.endMs - 1))
    }
    var anchor by anchorState
    var schedule by remember(row.ref, window, feeds, overrides[key.mediaId], selections[row.ref.sourceId], versions[row.ref.sourceId], revision) { mutableStateOf<GuideSchedule?>(null) }
    var read by remember(row.ref, window, feeds, overrides[key.mediaId], selections[row.ref.sourceId], versions[row.ref.sourceId], revision) { mutableStateOf(DayRead.LOADING) }
    var notice by remember(row.ref, window, schedule) { mutableStateOf(false) }
    LaunchedEffect(repository, row.ref, window, feeds, overrides[key.mediaId], selections[row.ref.sourceId], versions[row.ref.sourceId], revision) {
        delay(120)
        try {
            val result = repository.cachedSchedulesForRefs(listOf(row.ref), window)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (repository.cacheRevision.value != revision) return@LaunchedEffect
            schedule = result?.singleOrNull()
            read = if (result == null) DayRead.NO_CACHE else DayRead.READY
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { read = DayRead.FAILED }
    }
    val archiveIds = rememberArchiveIndicators(graph.catalogReader, listOf(row.ref), listOfNotNull(schedule), now, revision)[key].orEmpty()
    val cells = remember(window, schedule) { GuidePolicy.cells(window, schedule) }
    val selectedIndex = remember(cells, anchorState) {
        derivedStateOf(structuralEqualityPolicy()) { GuideTimeline.focusIndex(cells, anchorState.longValue) }
    }
    val actualFocus = remember(row.ref, window) { mutableIntStateOf(-1) }
    val list = rememberLazyListState()
    val focus = remember(row.ref) { FocusRequester() }
    val configuration = LocalConfiguration.current
    val time = remember(configuration) { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val date = remember(configuration) { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val dateTime = remember(configuration) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val weekday = remember(configuration) { SimpleDateFormat("EEE", Locale.getDefault()) }
    val shortDate = remember(configuration) { SimpleDateFormat("d MMM", Locale.getDefault()) }
    fun range(cell: GuideCell) = time.format(Date(cell.programme?.startMs ?: cell.startMs)) + " – " +
        time.format(Date(cell.programme?.endMs ?: cell.endMs))
    fun moveDay(direction: Int) {
        val next = (day + direction).coerceIn(-7, 7)
        if (next != day) {
            val nextWindow = GuideDayWindow.at(openedAt, next)
            anchor = if (direction < 0) nextWindow.endMs - 1 else nextWindow.startMs
            day = next
        }
    }
    LaunchedEffect(row.ref, window, read, active) {
        val index = GuideTimeline.focusIndex(cells, anchor)
        list.scrollToItem(index)
        if (active) {
            repeat(10) {
                withFrameNanos {}
                if (actualFocus.intValue >= 0 &&
                    (actualFocus.intValue == index || selectedIndex.value != index)) return@LaunchedEffect
                runCatching { focus.requestFocus() }
            }
        }
    }
    val noData = stringResource(when (read) {
        DayRead.LOADING -> R.string.ui_loading
        DayRead.NO_CACHE -> R.string.epg_no_published_cache
        DayRead.FAILED -> R.string.ui_load_failed
        DayRead.READY -> R.string.guide_no_information
    })
    Column(listModifier.background(liveOverlayPanelColor, liveOverlayPanelShape).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showLogos) LiveLogo(row.ref, Modifier.size(48.dp, 44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.title, color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(remember(date, window.startMs) { date.format(Date(window.startMs)) }, color = C.Text, fontSize = 13.sp)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(cells, key = { _, cell -> cell.startMs }) { index, cell ->
                val programme = cell.programme
                val live = now in cell.startMs until cell.endMs
                val progress = if (live && programme != null && prefs.showProgress)
                    ((now - programme.startMs).toDouble() / (programme.endMs - programme.startMs)).toFloat().coerceIn(0f, 1f) else null
                val archived = programme != null && programme.id in archiveIds && programme.endMs <= now
                val isSelected by remember(selectedIndex, index) {
                    derivedStateOf(structuralEqualityPolicy()) { selectedIndex.value == index }
                }
                val timeRange = remember(cell, time) { range(cell) }
                LiveOverlayRow(programme?.title ?: noData, {
                    when {
                        live && read != DayRead.LOADING -> onWatch()
                        archived && programme != null && onArchive != null -> onArchive(programme)
                        programme != null && programme.endMs <= now -> notice = true
                        else -> Unit
                    }
                }, modifier = Modifier.focusProperties { canFocus = active }.then(if (isSelected) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged {
                        if (it.isFocused) actualFocus.intValue = index
                        else if (actualFocus.intValue == index) actualFocus.intValue = -1
                        if (it.isFocused && active && read != DayRead.LOADING &&
                            anchor !in cell.startMs until cell.endMs) {
                            anchor = if (live) now else cell.startMs
                            notice = false
                        }
                    }.onPreviewKeyEvent { event ->
                        val direction = when {
                            event.key == Key.DirectionUp && index == 0 -> -1
                            event.key == Key.DirectionDown && index == cells.lastIndex -> 1
                            else -> 0
                        }
                        if (direction == 0) false else {
                            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) moveDay(direction)
                            true
                        }
                    }, selected = live || (active && isSelected),
                    subtitle = if (read == DayRead.READY) timeRange + if (live) " · " + stringResource(R.string.guide_now) else "" else null,
                    currentProgress = progress, programmeTitle = programme != null, guideRow = true,
                    trailing = if (programme != null) ({
                        val weekdayLabel = remember(weekday, programme.startMs) { weekday.format(Date(programme.startMs)) }
                        val dateLabel = remember(shortDate, programme.startMs) { shortDate.format(Date(programme.startMs)) }
                        // One non-focusable date column, aligned across rows. The
                        // archive icon stays on the programme side of the divider.
                        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) {
                                if (archived) Text("↶", color = C.Accent, fontSize = 16.sp)
                            }
                            Box(Modifier.width(1.dp).fillMaxHeight().background(C.Divider))
                            Column(Modifier.width(66.dp).fillMaxHeight()
                                .background(C.Raised.copy(alpha = .65f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)) {
                                Text(weekdayLabel, color = C.Text, fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold, lineHeight = 14.sp,
                                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(dateLabel, color = C.Text, fontSize = 13.sp,
                                    lineHeight = 15.sp, textAlign = TextAlign.Center,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }) else null)
            }
        }
    }
    LiveProgrammeDetailPanel(detailModifier) {
            val selected = cells[selectedIndex.value].programme
            Text(row.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = C.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(selected?.title ?: noData, fontSize = 21.sp, color = if (selected != null) C.Accent else C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            selected?.let { entry ->
                Text(remember(dateTime, time, entry.startMs, entry.endMs) {
                    dateTime.format(Date(entry.startMs)) + " – " + time.format(Date(entry.endMs))
                }, fontSize = 14.sp, color = C.Text)
                if (now in entry.startMs until entry.endMs && prefs.showProgress) {
                    val fraction = ((now - entry.startMs).toDouble() / (entry.endMs - entry.startMs)).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(3.dp).background(C.Divider)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(C.Accent))
                    }
                    val seconds = ((entry.endMs - now) / 1000L).coerceAtLeast(0)
                    val remaining = if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
                        else "%02d:%02d".format(seconds / 60, seconds % 60)
                    Text(stringResource(R.string.osd_remaining, remaining),
                        fontSize = 13.sp, color = C.Text)
                }
                if (entry.id in archiveIds && entry.endMs <= now)
                    Text("↶ " + stringResource(R.string.guide_archive_available), color = C.Accent, fontSize = 14.sp)
                if (notice && entry.endMs <= now) {
                    val message = if (onArchive == null) R.string.guide_archive_pending
                        else archiveDiagnosticMessage(graph.catalogReader, row.ref, entry, now, revision)
                    Text(stringResource(message), color = C.Accent, fontSize = 14.sp)
                }
                Text(entry.description?.takeIf { it.isNotBlank() } ?: stringResource(R.string.guide_no_information),
                    color = C.Text, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 9, overflow = TextOverflow.Ellipsis)
            }
    }
}

/** Separate restart scope for the description, not the programme list. */
@Composable
private fun LiveProgrammeDetailPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.55f).background(liveOverlayPanelColor, liveOverlayPanelShape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}
