package app.lunatv.player.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.playback.LiveTarget
import app.lunatv.player.playback.LiveZap
import app.lunatv.player.ui.components.LiveLogo
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.player.ui.guide.halfHourStart
import app.lunatv.player.LunaApplication
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private enum class LiveLevel { CHANNELS, GROUPS, MAIN }

internal val liveOverlayPanelColor = C.Background.copy(alpha = .80f)
internal val liveOverlayPanelShape = RoundedCornerShape(6.dp)

@Composable
internal fun LiveOverlayRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                           selected: Boolean = false, symbol: String = "", subtitle: String? = null,
                           currentProgress: Float? = null, supportingText: String? = null,
                           leading: (@Composable () -> Unit)? = null, programmeTitle: Boolean = false,
                           trailing: (@Composable () -> Unit)? = null, categoryTitle: Boolean = false,
                           guideRow: Boolean = false) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth()
        .heightIn(min = if (guideRow) 44.dp else if (supportingText != null) 48.dp else 34.dp)
        .lunaFocusFrame(selected = selected),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        border = app.lunatv.player.ui.theme.lunaButtonBorder(),
        colors = ButtonDefaults.colors(containerColor = if (selected) C.Focus.copy(alpha = .60f) else C.Surface.copy(alpha = .18f),
            contentColor = C.Text, focusedContainerColor = C.Focus, focusedContentColor = C.Text,
            pressedContainerColor = C.Focus, pressedContentColor = C.Text),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth().then(if (guideRow) Modifier.height(IntrinsicSize.Min) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (subtitle != null) Text(subtitle, color = C.Text, fontSize = if (guideRow) 12.sp else 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(label, color = if (programmeTitle) C.Accent else C.Text,
                    fontSize = if (guideRow) 14.sp else if (categoryTitle) 15.sp else if (supportingText != null) 14.sp else 12.sp,
                    fontWeight = if (categoryTitle || supportingText != null) FontWeight.Bold else null,
                    maxLines = if (supportingText != null) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (supportingText != null) Text(supportingText, color = C.Accent, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                currentProgress?.let { progress ->
                    Box(Modifier.fillMaxWidth().height(2.dp).background(C.Divider)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(C.Accent))
                    }
                }
            }
            trailing?.invoke()
            if (symbol.isNotEmpty()) Text(symbol, color = C.Text, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun LiveChannelPanel(target: LiveTarget, onSelect: (LiveZap, Int) -> Unit,
                              onNavigate: ((Section) -> Unit)?, onClosed: () -> Unit, showNumbers: Boolean = true, showLogos: Boolean = true,
                              onArchive: ((LiveZap, Int, GuideProgramme) -> Unit)? = null, archiveProgramme: GuideProgramme? = null) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    var level by remember { mutableStateOf(LiveLevel.CHANNELS) }
    var selectedQueue by remember(target.queue) { mutableStateOf(target.queue) }
    val rows = selectedQueue.rows
    val guidePrefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = GuidePreferences())
    val groups = target.queue.groups
    val group = selectedQueue.groupId
    val activeIndex = remember(selectedQueue, target.ref) {
        if (selectedQueue === target.queue) target.index
        else rows.indexOfFirst { it.ref.stableId == target.ref.stableId }
    }
    var focusedIndex by remember(selectedQueue, target.ref) { mutableIntStateOf(activeIndex.coerceAtLeast(0)) }
    var epgFocused by remember(selectedQueue) { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val focusedRow = rows.getOrNull(focusedIndex)
    val repository = remember(graph, rows) { graph.guideRepository(rows) }
    val channelFocus = remember { FocusRequester() }
    val channelList = rememberLazyListState(initialFirstVisibleItemIndex = activeIndex.coerceAtLeast(0))
    val openedAt = remember { System.currentTimeMillis() }
    var now by remember { mutableLongStateOf(openedAt) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    fun close(action: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        onClosed()
        action?.invoke()
    }
    fun selectGroup(id: String?) {
        target.queue.forGroup(id)?.let { selectedQueue = it; epgFocused = false; level = LiveLevel.CHANNELS }
    }
    fun back() {
        when {
            epgFocused -> epgFocused = false
            level == LiveLevel.MAIN -> level = LiveLevel.GROUPS
            level == LiveLevel.GROUPS -> level = LiveLevel.CHANNELS
            else -> close()
        }
    }
    fun selectChannel(index: Int) { close { onSelect(selectedQueue, index) } }
    PlayerOverlayDialog(onClosed = ::back) {
        Row(Modifier.fillMaxSize().padding(8.dp).onPreviewKeyEvent { e ->
            val left = e.key == Key.DirectionLeft
            val right = e.key == Key.DirectionRight
            if (!left && !right) false else {
                if (!closing && e.type == KeyEventType.KeyUp && !e.nativeKeyEvent.isCanceled) {
                    when {
                        epgFocused && left -> epgFocused = false
                        epgFocused -> Unit
                        level == LiveLevel.CHANNELS && right && focusedRow != null -> epgFocused = true
                        level == LiveLevel.CHANNELS && left -> level = LiveLevel.GROUPS
                        level == LiveLevel.GROUPS && right -> level = LiveLevel.CHANNELS
                        level == LiveLevel.GROUPS && left && onNavigate != null -> level = LiveLevel.MAIN
                        level == LiveLevel.MAIN && right -> level = LiveLevel.GROUPS
                    }
                }
                true
            }
        }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (level == LiveLevel.CHANNELS && epgFocused && focusedRow != null) {
                // Only one left-hand panel exists in the focus tree at any time.
                val enteredAt = remember(focusedRow.ref) { now }
                val slide = remember { Animatable(-1f) }
                LaunchedEffect(Unit) { slide.animateTo(0f, tween(180)) }
                LiveProgrammeColumns(focusedRow, repository, now, enteredAt, true, { selectChannel(focusedIndex) },
                    Modifier.weight(.38f).fillMaxHeight().graphicsLayer { translationX = size.width * slide.value },
                    Modifier.weight(.62f).fillMaxHeight(), showLogos = showLogos,
                    onArchive = onArchive?.let { watch -> { programme -> close { watch(selectedQueue, focusedIndex, programme) } } },
                    initialArchiveMs = archiveProgramme?.takeIf { it.channel == GuideChannelKey.live(focusedRow) }?.startMs)
            } else {
                Column(Modifier.weight(.38f).fillMaxHeight().background(liveOverlayPanelColor, liveOverlayPanelShape).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(stringResource(when (level) {
                        LiveLevel.CHANNELS -> R.string.osd_channels
                        LiveLevel.GROUPS -> R.string.ui_groups
                        LiveLevel.MAIN -> R.string.brand
                    }), fontSize = 19.sp, color = C.Text)
                    if (level == LiveLevel.CHANNELS) Text(groups.firstOrNull { it.id == group }?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(if (group == null) R.string.catalog_all else R.string.catalog_ungrouped),
                        fontSize = 12.sp, color = C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    key(level) {
                        val menuFocus = remember { FocusRequester() }
                        val menuList = rememberLazyListState()
                        val list = if (level == LiveLevel.CHANNELS) channelList else menuList
                        val active = when (level) {
                            LiveLevel.CHANNELS -> focusedIndex.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
                            LiveLevel.GROUPS -> groups.indexOfFirst { it.id == group } + 1
                            LiveLevel.MAIN -> 0
                        }
                        // Read current programmes only for the visible page and its neighbours.
                        // The published cache is the sole source; scrolling never requests a refresh.
                        val programmes = if (level == LiveLevel.CHANNELS) {
                            val feeds by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
                            val mappings by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
                            val revision by repository.cacheRevision.collectAsStateWithLifecycle()
                            val page by remember(channelList) { derivedStateOf { (channelList.firstVisibleItemIndex / 25) * 25 } }
                            val refs = remember(rows, page) {
                                val start = page.coerceIn(0, rows.size)
                                rows.subList(start, minOf(rows.size, start + 50)).map { it.ref }
                            }
                            // Share the same half-hour-aligned window as the grid.
                            // The clock updates progress locally, not the database key.
                            val start = halfHourStart(now)
                            val window = remember(start) { GuideWindow(start, start + GuideTimeline.WINDOW_MS) }
                            var schedules by remember(repository, feeds, mappings, revision) {
                                mutableStateOf<List<GuideSchedule>>(emptyList())
                            }
                            LaunchedEffect(repository, refs, window, feeds, mappings, revision) {
                                try {
                                    // Visible channels first, even when the current channel is
                                    // halfway through a large playlist page.
                                    if (refs.size > 12) {
                                        val first = (channelList.firstVisibleItemIndex - page).coerceIn(0, refs.lastIndex)
                                        val visible = refs.subList(first, minOf(refs.size, first + 12))
                                        val quick = repository.cachedSchedulesForRefs(visible, window)
                                        if (quick != null) {
                                            schedules = quick
                                            val rest = repository.cachedSchedulesForRefs(refs.filterNot { it in visible }, window)
                                            if (rest != null && repository.cacheRevision.value == revision) schedules = quick + rest
                                        } else schedules = repository.cachedSchedulesForRefs(refs, window).orEmpty()
                                    } else schedules = repository.cachedSchedulesForRefs(refs, window).orEmpty()
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { /* Keep already loaded visible schedules. */ }
                            }
                            remember(schedules, now) {
                                schedules.mapNotNull { schedule ->
                                    GuidePolicy.current(schedule, now)?.let { schedule.channel to it }
                                }.toMap()
                            }
                        } else emptyMap()
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when (level) {
                                LiveLevel.CHANNELS -> itemsIndexed(rows, key = { _, row -> row.ref.stableId }) { i, row ->
                                    val programme = programmes[GuideChannelKey.live(row)]
                                        ?.takeIf { now in it.startMs until it.endMs }
                                    val title = row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) }
                                    val number = if (showNumbers) row.number?.takeIf { it.isNotBlank() }
                                        ?: (row.ref.ordinal + 1).toString() else null
                                    val progress = programme?.takeIf { guidePrefs.showProgress }?.let {
                                        ((now - it.startMs).toDouble() / (it.endMs - it.startMs)).toFloat().coerceIn(0f, 1f)
                                    }
                                    LiveOverlayRow(listOfNotNull(number, title).joinToString(" · "), { selectChannel(i) },
                                        Modifier.then(if (i == focusedIndex) Modifier.focusRequester(channelFocus) else Modifier)
                                            .onFocusChanged { if (it.isFocused) focusedIndex = i },
                                        selected = i == activeIndex,
                                        symbol = if (i == activeIndex) "▶" else "",
                                        supportingText = programme?.title.orEmpty(),
                                        currentProgress = progress,
                                        leading = { if (showLogos) LiveLogo(row.ref, Modifier.size(44.dp, 40.dp)) })
                                }
                                LiveLevel.GROUPS -> {
                                    item { LiveOverlayRow(stringResource(R.string.catalog_all), { selectGroup(null) },
                                        if (active == 0) Modifier.focusRequester(menuFocus) else Modifier, selected = group == null, categoryTitle = true) }
                                    itemsIndexed(groups, key = { _, g -> g.id }) { i, g ->
                                        LiveOverlayRow(g.name.ifBlank { stringResource(R.string.catalog_ungrouped) }, { selectGroup(g.id) },
                                            if (i + 1 == active) Modifier.focusRequester(menuFocus) else Modifier, selected = group == g.id, categoryTitle = true)
                                    }
                                }
                                LiveLevel.MAIN -> itemsIndexed(Section.entries.toList(), key = { _, section -> section.name }) { i, section ->
                                    LiveOverlayRow(stringResource(when (section) {
                                        Section.TV -> R.string.nav_tv
                                        Section.MOVIES -> R.string.nav_movies
                                        Section.SERIES -> R.string.nav_series
                                        Section.FAVORITES -> R.string.nav_favorites
                                        Section.HISTORY -> R.string.nav_history
                                        Section.SETTINGS -> R.string.nav_settings
                                    }), { close { onNavigate?.invoke(section) } },
                                        if (i == 0) Modifier.focusRequester(menuFocus) else Modifier)
                                }
                            }
                        }
                        LaunchedEffect(level, selectedQueue) {
                            if (level == LiveLevel.CHANNELS && rows.isEmpty()) return@LaunchedEffect
                            // Reuse the channel list state after EPG closes; do not jump to the top.
                            withFrameNanos {}
                            if (list.layoutInfo.visibleItemsInfo.none { it.index == active }) list.scrollToItem(active)
                            val focus = if (level == LiveLevel.CHANNELS) channelFocus else menuFocus
                            repeat(10) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect }
                        }
                    }
                }
                Spacer(Modifier.weight(.62f))
            }
        }
    }
}

@Composable
private fun PlayerOverlayDialog(onClosed: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClosed, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        // Keep the modal focus boundary, but let the underlying player's SurfaceView
        // remain visible. Android's default dim layer would darken it a second time.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let { dialog ->
                dialog.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                dialog.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                dialog.setDimAmount(0f)
                WindowCompat.setDecorFitsSystemWindows(dialog, false)
                dialog.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                WindowInsetsControllerCompat(dialog, dialog.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        content()
    }
}

@Composable
internal fun PlayerGuidePanel(target: LiveTarget, onSelect: (Int) -> Unit, onClosed: () -> Unit,
                              showNumbers: Boolean = true, showLogos: Boolean = true, isFavorite: (app.lunatv.core.PlaylistListing) -> Boolean = { false },
                              onArchive: ((Int, GuideProgramme) -> Unit)? = null, archiveProgramme: GuideProgramme? = null) {
    val rows = target.queue.rows
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val repository = remember(graph, rows) { graph.guideRepository(rows) }
    var closing by remember(target.ref) { mutableStateOf(false) }
    fun close(action: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        onClosed()
        action?.invoke()
    }
    PlayerOverlayDialog({ close() }) {
        Box(Modifier.fillMaxSize().background(C.Background.copy(alpha = .70f)).padding(12.dp)) {
            GuideScreen(rows, target.ref.stableId, { close() }, onWatch = { row ->
                val index = target.queue.rows.indexOfFirst { it.ref === row.ref }
                if (index >= 0) close { onSelect(index) }
            }, repository = repository, videoOverlay = true, showNumbers = showNumbers, showLogos = showLogos,
                isFavorite = isFavorite, onArchive = onArchive?.let { watch -> { row, programme ->
                    val index = rows.indexOfFirst { it.ref.stableId == row.ref.stableId }
                    if (index >= 0) close { watch(index, programme) }
                } }, initialArchiveMs = archiveProgramme?.takeIf {
                    it.channel == GuideChannelKey(target.ref.sourceId, target.ref.stableId)
                }?.startMs)
        }
    }
}
