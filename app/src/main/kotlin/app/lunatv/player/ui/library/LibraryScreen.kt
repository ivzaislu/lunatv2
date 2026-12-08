package app.lunatv.player.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.MediaKind
import app.lunatv.player.R
import app.lunatv.player.data.LibraryEntry
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.components.*
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.vod.VodLoad
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.text.DateFormat
import java.util.Date

private enum class LibraryFilter(val label: Int) {
    ALL(R.string.ui_all), TV(R.string.nav_tv), MOVIES(R.string.nav_movies), SERIES(R.string.nav_series);
    fun includes(kind: MediaKind) = when (this) {
        ALL -> true
        TV -> kind == MediaKind.LIVE
        MOVIES -> kind == MediaKind.MOVIE
        SERIES -> kind == MediaKind.SERIES || kind == MediaKind.EPISODE
    }
}

@Composable
internal fun LibraryScreen(favorite: Boolean, onPlayback: (PlaybackLaunch) -> Unit,
                           vm: LibraryViewModel = viewModel()) {
    val error by vm.error.collectAsStateWithLifecycle()
    val flow = remember(vm) { vm.entries.map<List<LibraryEntry>, VodLoad<List<LibraryEntry>>> { VodLoad.Ready(it) }
        .catch { emit(VodLoad.Failed) } }
    val state by flow.collectAsStateWithLifecycle(initialValue = VodLoad.Loading)
    var confirm by remember(favorite) { mutableStateOf(false) }
    var filter by rememberSaveable(favorite) { mutableStateOf(LibraryFilter.ALL) }
    var context by remember(favorite, filter) { mutableStateOf<ContextTarget<LibraryEntry>?>(null) }
    val first = remember(favorite) { FocusRequester() }
    val list = remember(favorite, filter) { LazyListState() }
    DisposableEffect(vm, favorite) { onDispose { vm.cancelLaunch() } }
    BackHandler(enabled = confirm) { confirm = false }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error) {
            Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            TvButton(stringResource(R.string.ui_clear), vm::dismissError)
        }
        when (val load = state) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            is VodLoad.Ready -> {
                val all = if (favorite) load.data.filter { it.favoriteAt != null }.sortedByDescending { it.favoriteAt }
                    else load.data.filter { it.watchedAt != null }.sortedByDescending { it.watchedAt }
                val rows = all.filter { filter.includes(it.item.key.kind) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    items(LibraryFilter.entries, key = { it.name }) { type ->
                        val count = all.count { type.includes(it.item.key.kind) }
                        TvButton(stringResource(type.label) + " · " + count, { filter = type },
                            Modifier.then(if (type == filter) Modifier.focusRequester(first) else Modifier),
                            selected = type == filter)
                    }
                    if (!favorite && all.isNotEmpty()) item {
                        TvButton(stringResource(R.string.ui_clear_history), { confirm = true })
                    }
                }
                LaunchedEffect(favorite) {
                    repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
                }
                if (confirm) {
                    Text(stringResource(R.string.ui_confirm_clear_history), color = C.Text, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton(stringResource(R.string.ui_clear_history), { vm.clearHistory(); confirm = false })
                        TvButton(stringResource(R.string.cancel), { confirm = false })
                    }
                }
                if (rows.isEmpty()) Text(stringResource(R.string.ui_library_empty), color = C.Secondary)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows, key = { it.item.key.digest }) { entry ->
                        val node = remember(entry.item.key) { FocusRequester() }
                        val canPlay = entry.item.key.kind == MediaKind.LIVE
                        val title = entry.item.title.ifBlank { stringResource(R.string.ui_unknown_title) }
                        val type = stringResource(when (entry.item.key.kind) {
                            MediaKind.LIVE -> R.string.nav_tv
                            MediaKind.MOVIE -> R.string.nav_movies
                            MediaKind.SERIES, MediaKind.EPISODE -> R.string.nav_series
                        })
                        val date = (if (favorite) entry.favoriteAt else entry.watchedAt)?.let {
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
                        }
                        val progress = if (entry.item.key.kind == MediaKind.MOVIE || entry.item.key.kind == MediaKind.EPISODE) {
                            if (entry.progress.completed) stringResource(R.string.ui_library_watched)
                            else entry.progress.durationMs?.takeIf { it > 0 }?.let {
                                stringResource(R.string.ui_library_progress,
                                    (100.0 * entry.progress.positionMs / it).toInt().coerceIn(0, 100))
                            }
                        } else null
                        val metadata = listOfNotNull(type, date, progress).joinToString(" · ")
                        fun open() {
                            if (canPlay) vm.play(entry, onPlayback)
                            else context = ContextTarget(entry, node)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingRow(title, ::open, Modifier.weight(1f).focusRequester(node).returnFocus()
                                .contextPress(::open) { context = ContextTarget(entry, node) },
                                value = metadata, symbol = if (canPlay) "▶" else "›", channelTitle = canPlay)
                            CompactAction("×", stringResource(R.string.ui_remove), { vm.remove(entry.item.key, favorite) })
                        }
                    }
                }
                val target = context
                val entry = target?.item?.let { saved -> all.firstOrNull { it.item.key == saved.item.key } }
                ItemContextPanel(entry?.item?.title, target?.focus, if (entry == null) emptyList() else buildList {
                    if (entry.item.key.kind == MediaKind.LIVE)
                        add(ContextAction(stringResource(R.string.ui_watch), { vm.play(entry, onPlayback) }, false))
                    add(ContextAction(stringResource(R.string.ui_remove), { vm.remove(entry.item.key, favorite) }, false))
                }, onClosed = { context = null })
            }
        }
    }
}
