package app.lunatv.player.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.vod.VodLoad
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable
internal fun LibraryScreen(favorite: Boolean, onPlayback: (PlaybackLaunch) -> Unit,
                           vm: LibraryViewModel = viewModel()) {
    val error by vm.error.collectAsStateWithLifecycle()
    val flow = remember(vm) { vm.entries.map<List<LibraryEntry>, VodLoad<List<LibraryEntry>>> { VodLoad.Ready(it) }
        .catch { emit(VodLoad.Failed) } }
    val state by flow.collectAsStateWithLifecycle(initialValue = VodLoad.Loading)
    var confirm by remember(favorite) { mutableStateOf(false) }
    DisposableEffect(vm, favorite) { onDispose { vm.cancelLaunch() } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (error) {
            Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            TvButton(stringResource(R.string.ui_clear), vm::dismissError)
        }
        when (val load = state) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            is VodLoad.Ready -> {
                val rows = if (favorite) load.data.filter { it.favoriteAt != null }.sortedByDescending { it.favoriteAt }
                    else load.data.filter { it.watchedAt != null }.sortedByDescending { it.watchedAt }
                if (!favorite && rows.isNotEmpty()) {
                    if (confirm) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton(stringResource(R.string.ui_confirm_clear_history), { vm.clearHistory(); confirm = false })
                        TvButton(stringResource(R.string.ui_clear), { confirm = false })
                    } else TvButton(stringResource(R.string.ui_clear_history), { confirm = true })
                }
                if (rows.isEmpty()) Text(stringResource(R.string.ui_library_empty), color = C.Secondary)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rows, key = { it.item.key.digest }) { entry ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.item.title.ifBlank { stringResource(R.string.ui_unknown_title) },
                                    color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val kind = when (entry.item.key.kind) {
                                    MediaKind.LIVE -> R.string.nav_tv
                                    MediaKind.MOVIE -> R.string.nav_movies
                                    MediaKind.SERIES, MediaKind.EPISODE -> R.string.nav_series
                                }
                                Text(stringResource(kind), color = C.Secondary, fontSize = 12.sp)
                            }
                            TvButton(stringResource(R.string.ui_watch), { vm.play(entry, onPlayback) },
                                enabled = entry.item.key.kind == MediaKind.LIVE)
                            TvButton(stringResource(R.string.ui_remove), { vm.remove(entry.item.key, favorite) })
                        }
                    }
                }
            }
        }
    }
}
