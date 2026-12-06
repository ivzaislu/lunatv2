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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.playback.LiveTarget
import app.lunatv.player.ui.components.SidePanel
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.theme.LunaColors as C

private enum class LiveLevel { CHANNELS, GROUPS, MAIN }

@Composable
internal fun LiveChannelPanel(target: LiveTarget, onSelect: (Int) -> Unit,
                              onNavigate: ((Section) -> Unit)?, onClosed: () -> Unit) {
    var level by remember { mutableStateOf(LiveLevel.CHANNELS) }
    var group by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var closing by remember { mutableStateOf(false) }
    val rows = target.queue.rows
    val groups = remember(target.queue) {
        val present = rows.groupingBy { it.groupId }.eachCount()
        target.queue.groups.filter { it.id in present }
    }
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
                val filtered = remember(group, target.queue) {
                    if (group == null) rows.indices.toList() else rows.indices.filter { rows[it].groupId == group }
                }
                val active = when (level) {
                    LiveLevel.CHANNELS -> filtered.indexOf(target.index).coerceAtLeast(0)
                    LiveLevel.GROUPS -> groups.indexOfFirst { it.id == group } + 1
                    LiveLevel.MAIN -> 0
                }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(when (level) {
                        LiveLevel.CHANNELS -> R.string.osd_channels
                        LiveLevel.GROUPS -> R.string.ui_groups
                        LiveLevel.MAIN -> R.string.brand
                    }), fontSize = 20.sp, color = C.Text)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (level) {
                            LiveLevel.CHANNELS -> itemsIndexed(filtered, key = { _, i -> rows[i].ref.stableId }) { i, index ->
                                val row = rows[index]
                                SettingRow(listOfNotNull(row.number, row.title).joinToString("  ").ifBlank {
                                    stringResource(R.string.catalog_channel, row.ref.ordinal + 1)
                                }, { choose { onSelect(index) } },
                                    if (i == active) Modifier.focusRequester(focus) else Modifier,
                                    selected = index == target.index, symbol = if (index == target.index) "▶" else "")
                            }
                            LiveLevel.GROUPS -> {
                                item { SettingRow(stringResource(R.string.catalog_all), { group = null; level = LiveLevel.CHANNELS },
                                    if (active == 0) Modifier.focusRequester(focus) else Modifier, selected = group == null) }
                                itemsIndexed(groups, key = { _, g -> g.id }) { i, g ->
                                    SettingRow(g.name.ifBlank { stringResource(R.string.catalog_ungrouped) },
                                        { group = g.id; level = LiveLevel.CHANNELS },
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
                LaunchedEffect(level, group) {
                    if (level != LiveLevel.CHANNELS || filtered.isNotEmpty()) {
                        list.scrollToItem(active)
                        repeat(10) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlayerGuidePanel(target: LiveTarget, onSelect: (Int) -> Unit, onClosed: () -> Unit) {
    val rows = target.queue.rows
    Dialog(onDismissRequest = onClosed, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(12.dp).background(C.Background.copy(alpha = .96f)).padding(12.dp)) {
            GuideScreen(rows, target.ref.stableId, onClosed, onWatch = { row ->
                val index = target.queue.rows.indexOfFirst { it.ref === row.ref }
                onClosed()
                if (index >= 0) onSelect(index)
            })
        }
    }
}
