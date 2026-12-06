package app.lunatv.player.ui.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import app.lunatv.player.ui.theme.LunaDimensions as D
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import app.lunatv.player.ui.components.ArtworkImage
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun CatalogScreen(onPlayback: (PlaybackLaunch) -> Unit, onManage: () -> Unit,
                           vm: CatalogViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    DisposableEffect(vm) { vm.activate(); onDispose { vm.deactivate() } }
    BackHandler(enabled = state.groupId != null || state.page > 0) {
        if (state.page > 0) vm.page(0) else vm.group(null)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.sources.isEmpty()) {
            Text(stringResource(R.string.catalog_empty), color = C.Secondary, fontSize = 17.sp)
            TvButton(stringResource(R.string.playlists), onManage)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.sources, key = { it.sourceId }) { source ->
                    TvButton(source.name.take(120), { vm.source(source.sourceId) },
                        selected = state.sourceId == source.sourceId)
                }
                item { TvButton(stringResource(R.string.playlists), onManage) }
            }
            if (state.loading) Text(stringResource(R.string.catalog_loading), color = C.Secondary)
            if (state.failed) {
                Text(stringResource(R.string.catalog_read_error), color = C.Text)
                TvButton(stringResource(R.string.catalog_reload), vm::refresh)
            }
            if (!state.loading && state.rows.isNotEmpty()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val showInfo = maxWidth >= 620.dp
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    LazyColumn(Modifier.width(D.GroupWidth).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Text(stringResource(R.string.ui_groups), color = C.Secondary, fontSize = 12.sp) }
                        item {
                            TvButton(stringResource(R.string.catalog_all), { vm.group(null) },
                                Modifier.fillMaxWidth(), selected = state.groupId == null)
                        }
                        items(state.groups, key = { it.id }) { group ->
                            val name = group.name.ifBlank { stringResource(R.string.catalog_ungrouped) }
                            TvButton(name.take(80) + " (" + group.count + ")", { vm.group(group.id) },
                                Modifier.fillMaxWidth(), selected = state.groupId == group.id)
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvButton("‹", { vm.page(state.page - 1) },
                                enabled = state.page > 0)
                            Text(stringResource(R.string.catalog_page, state.page + 1, state.pages),
                                color = C.Secondary, modifier = Modifier.padding(vertical = 12.dp))
                            TvButton("›", { vm.page(state.page + 1) },
                                enabled = state.page + 1 < state.pages)
                        }
                        val list = rememberLazyListState()
                        val focus = remember { FocusRequester() }
                        // A remembered target avoids moving focus while D-pad updates focusedId.
                        val target = remember(state.sourceId, state.revision, state.groupId, state.page, state.loading) {
                            state.focusedId ?: state.rows.firstOrNull()?.ref?.stableId
                        }
                        LaunchedEffect(state.sourceId, state.revision, state.groupId, state.page, state.loading) {
                            val position = state.rows.indexOfFirst { it.ref.stableId == target }
                            if (position >= 0) {
                                list.scrollToItem(position)
                                repeat(10) {
                                    withFrameNanos { }
                                    if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
                                }
                            }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.rows, key = { it.ref.stableId }) { channel ->
                                val title = channel.title.ifBlank {
                                    stringResource(R.string.catalog_channel, channel.ref.ordinal + 1)
                                }.take(160)
                                val label = channel.number?.takeIf { it.isNotBlank() }?.take(12)?.let { "$it  $title" } ?: title
                                ChannelButton(label, channel, vm, { vm.play(channel, onPlayback) },
                                    Modifier.fillMaxWidth().then(if (channel.ref.stableId == target)
                                        Modifier.focusRequester(focus) else Modifier)
                                        .onFocusChanged { if (it.isFocused) vm.focus(channel.ref.stableId) }
                                        .testTag("channel_" + channel.ref.stableId))
                            }
                        }
                    }
                    if (showInfo) {
                        val row = state.rows.firstOrNull { it.ref.stableId == state.focusedId } ?: state.rows.first()
                        Column(Modifier.weight(0.9f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                .background(C.Background, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.ui_preview_pending), color = C.Secondary, fontSize = 12.sp)
                            }
                            Text(row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) },
                                color = C.Text, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(state.sources.firstOrNull { it.sourceId == row.ref.sourceId }?.name.orEmpty(),
                                color = C.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.ui_guide_pending), color = C.Secondary, fontSize = 13.sp)
                            TvButton(stringResource(R.string.ui_watch), { vm.play(row, onPlayback) }, Modifier.fillMaxWidth())
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun ChannelButton(label: String, channel: app.lunatv.core.PlaylistListing, vm: CatalogViewModel,
                          onClick: () -> Unit, modifier: Modifier) {
    Button(onClick = onClick, modifier = modifier.heightIn(min = 46.dp),
        colors = ButtonDefaults.colors(containerColor = C.Surface, contentColor = C.Text,
            focusedContainerColor = C.Accent, focusedContentColor = C.Background),
        scale = ButtonDefaults.scale(focusedScale = 1.02f),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArtworkImage(channel.ref, Modifier.width(42.dp).height(30.dp), load = { vm.logo(channel.ref) }) {
                Text("TV", color = C.Secondary, fontSize = 10.sp)
            }
            Text(label, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
