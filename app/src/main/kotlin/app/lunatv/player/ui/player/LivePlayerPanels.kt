package app.lunatv.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.playback.LiveTarget
import app.lunatv.player.playback.LiveZap
import app.lunatv.player.ui.components.SidePanel
import app.lunatv.player.ui.components.LiveLogo
import androidx.compose.ui.Alignment
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.player.ui.guide.GuideNowNextBlock
import androidx.compose.ui.platform.LocalContext
import app.lunatv.player.LunaApplication
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.theme.LunaColors as C

private enum class LiveLevel { CHANNELS, GROUPS, MAIN }

@Composable
internal fun LiveChannelPanel(target: LiveTarget, onSelect: (LiveZap, Int) -> Unit,
                              onNavigate: ((Section) -> Unit)?, onClosed: () -> Unit, showNumbers: Boolean = true, showLogos: Boolean = true) {
    var level by remember { mutableStateOf(LiveLevel.CHANNELS) }
    var selectedQueue by remember(target.queue) { mutableStateOf(target.queue) }
    val group = selectedQueue.groupId
    fun selectGroup(id: String?) { target.queue.forGroup(id)?.let { selectedQueue = it; level = LiveLevel.CHANNELS } }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var closing by remember { mutableStateOf(false) }
    val rows = selectedQueue.rows
    val groups = target.queue.groups
    fun right(close: () -> Unit) {
        when (level) {
            LiveLevel.MAIN -> level = LiveLevel.GROUPS
            LiveLevel.GROUPS -> level = LiveLevel.CHANNELS
            LiveLevel.CHANNELS -> { closing = true; close() }
        }
    }
    SidePanel(right = false, width = 300.dp, onClosed = {
        val action = pending
        onClosed()
        action?.invoke()
    }, onBack = if (level != LiveLevel.CHANNELS && !closing) ({ right {} }) else null) { close ->
        fun choose(action: () -> Unit) { if (!closing) { pending = action; closing = true; close() } }
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            val left = e.key == Key.DirectionLeft
            val rightKey = e.key == Key.DirectionRight
            if (!left && !rightKey) false else {
                if (!closing && e.type == KeyEventType.KeyUp && !e.nativeKeyEvent.isCanceled) {
                    if (rightKey) right(close)
                    else if (level == LiveLevel.CHANNELS) level = LiveLevel.GROUPS
                    else if (level == LiveLevel.GROUPS && onNavigate != null) level = LiveLevel.MAIN
                }
                true
            }
        }) {
            key(level) {
                val focus = remember { FocusRequester() }
                val list = rememberLazyListState()
                val activeIndex = remember(selectedQueue, target.ref) {
                    rows.indexOfFirst { it.ref.stableId == target.ref.stableId }
                }
                var focusedIndex by remember(selectedQueue, target.ref) { mutableIntStateOf(activeIndex.coerceAtLeast(0)) }
                val active = when (level) {
                    LiveLevel.CHANNELS -> activeIndex.coerceAtLeast(0)
                    LiveLevel.GROUPS -> groups.indexOfFirst { it.id == group } + 1
                    LiveLevel.MAIN -> 0
                }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(when (level) {
                        LiveLevel.CHANNELS -> R.string.osd_channels
                        LiveLevel.GROUPS -> R.string.ui_groups
                        LiveLevel.MAIN -> R.string.brand
                    }), fontSize = 20.sp, color = C.Text)
                    if (level == LiveLevel.CHANNELS) {
                        Text(groups.firstOrNull { it.id == group }?.name?.takeIf { it.isNotBlank() }
                            ?: stringResource(if (group == null) R.string.catalog_all else R.string.catalog_ungrouped),
                            fontSize = 12.sp, color = C.Secondary)
                        rows.getOrNull(focusedIndex)?.let { focused ->
                            GuideNowNextBlock(focused.ref, compact = true)
                        }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (level) {
                            LiveLevel.CHANNELS -> itemsIndexed(rows, key = { _, row -> row.ref.stableId }) { i, row ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (showLogos) LiveLogo(row.ref, Modifier.size(38.dp, 30.dp))
                                    SettingRow(listOfNotNull(row.number?.takeIf { showNumbers }, row.title).joinToString("  ").ifBlank {
                                        stringResource(R.string.catalog_channel, row.ref.ordinal + 1)
                                    }, { choose { onSelect(selectedQueue, i) } },
                                        Modifier.weight(1f).then(if (i == active) Modifier.focusRequester(focus) else Modifier)
                                            .onFocusChanged { if (it.isFocused) focusedIndex = i },
                                        selected = i == activeIndex, symbol = if (i == activeIndex) "▶" else "")
                                }
                            }
                            LiveLevel.GROUPS -> {
                                item { SettingRow(stringResource(R.string.catalog_all), { selectGroup(null) },
                                    if (active == 0) Modifier.focusRequester(focus) else Modifier, selected = group == null) }
                                itemsIndexed(groups, key = { _, g -> g.id }) { i, g ->
                                    SettingRow(g.name.ifBlank { stringResource(R.string.catalog_ungrouped) },
                                        { selectGroup(g.id) },
                                        if (i + 1 == active) Modifier.focusRequester(focus) else Modifier, selected = group == g.id)
                                }
                            }
                            LiveLevel.MAIN -> itemsIndexed(Section.entries.toList(), key = { _, s -> s.name }) { i, section ->
                                SettingRow(stringResource(when (section) {
                                    Section.TV -> R.string.nav_tv
                                    Section.MOVIES -> R.string.nav_movies
                                    Section.SERIES -> R.string.nav_series
                                    Section.FAVORITES -> R.string.nav_favorites
                                    Section.HISTORY -> R.string.nav_history
                                    Section.SETTINGS -> R.string.nav_settings
                                }), { choose { onNavigate?.invoke(section) } },
                                    if (i == 0) Modifier.focusRequester(focus) else Modifier)
                            }
                        }
                    }
                }
                LaunchedEffect(level, selectedQueue) {
                    if (level != LiveLevel.CHANNELS || rows.isNotEmpty()) {
                        list.scrollToItem(active)
                        repeat(10) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlayerGuidePanel(target: LiveTarget, onSelect: (Int) -> Unit, onClosed: () -> Unit,
                              showNumbers: Boolean = true, showLogos: Boolean = true, isFavorite: (app.lunatv.core.PlaylistListing) -> Boolean = { false }) {
    val rows = target.queue.rows
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val repository = remember(graph, rows) { graph.guideRepository(rows) }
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
        Box(Modifier.fillMaxSize().background(C.Background.copy(alpha = .60f)).padding(12.dp)) {
            GuideScreen(rows, target.ref.stableId, onClosed, onWatch = { row ->
                val index = target.queue.rows.indexOfFirst { it.ref === row.ref }
                onClosed()
                if (index >= 0) onSelect(index)
            }, repository = repository, videoOverlay = true, showNumbers = showNumbers, showLogos = showLogos,
                isFavorite = isFavorite)
        }
    }
}
