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
import app.lunatv.player.ui.components.CatalogSearch
import app.lunatv.player.ui.components.LocalOpenMainMenu
import app.lunatv.player.ui.components.openMenuOnLeft
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.core.CatalogOrder
import app.lunatv.core.CatalogQuery
import app.lunatv.core.LibraryItem
import app.lunatv.core.LibraryKey
import app.lunatv.player.ui.library.LibraryViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackOwner
import app.lunatv.player.playback.PlaybackMode
import app.lunatv.player.ui.player.ChannelPreview
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun CatalogScreen(owner: PlaybackOwner, onPlayback: (PlaybackLaunch) -> Unit, onManage: () -> Unit,
                           vm: CatalogViewModel = viewModel(), libraryVm: LibraryViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val openMenu = LocalOpenMainMenu.current
    val favoritesFlow = remember(libraryVm) { libraryVm.entries.map { rows ->
        rows.filter { it.favoriteAt != null }.map { it.item.key }.toSet()
    }.catch { emit(emptySet()) } }
    val favorites by favoritesFlow.collectAsStateWithLifecycle(initialValue = emptySet())
    val libraryError by libraryVm.error.collectAsStateWithLifecycle()
    val selectedRow = state.rows.firstOrNull { it.ref.stableId == state.focusedId } ?: state.rows.firstOrNull()
    DisposableEffect(vm, owner) { vm.activate(); onDispose { owner.closePreview(); vm.deactivate() } }
    var searching by remember(state.sourceId) { mutableStateOf(false) }
    var guide by remember(state.sourceId, state.revision, state.page, state.groupId, state.query) { mutableStateOf(false) }
    DisposableEffect(state.sourceId, state.revision, state.page, state.groupId, state.query, searching, guide) {
        onDispose { vm.cancelLaunch(); owner.closePreview() }
    }
    val preview = owner.mode == PlaybackMode.PREVIEW
    if (guide && state.rows.isNotEmpty() && !state.loading && !state.filtering) {
        GuideScreen(state.rows, state.focusedId, onClose = { guide = false },
            onWatch = { row -> vm.focus(row.ref.stableId); vm.play(row, onPlayback) })
        return
    }
    BackHandler(enabled = preview || searching || state.query.text.isNotEmpty() || state.groupId != null || state.page > 0) {
        when {
            preview -> owner.closePreview()
            searching -> searching = false
            state.page > 0 -> vm.page(0)
            state.query.text.isNotEmpty() -> vm.query(state.query.copy(text = ""))
            else -> vm.group(null)
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            if (searching) {
                CatalogSearch(state.query.text, onApply = { vm.query(state.query.copy(text = it)); searching = false },
                    onCancel = { searching = false })
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton(stringResource(R.string.ui_search), { searching = true }, selected = state.query.text.isNotEmpty())
                    TvButton(stringResource(when (state.query.order) {
                        CatalogOrder.SOURCE -> R.string.ui_order_source
                        CatalogOrder.TITLE_ASC -> R.string.ui_order_asc
                        CatalogOrder.TITLE_DESC -> R.string.ui_order_desc
                    }), { vm.query(state.query.copy(order = CatalogOrder.entries[(state.query.order.ordinal + 1) % CatalogOrder.entries.size])) })
                    if (state.query.text.isNotEmpty()) TvButton(stringResource(R.string.ui_clear), { vm.query(state.query.copy(text = "")) })
                    Text(stringResource(R.string.ui_catalog_count, state.resultCount), color = C.Secondary, fontSize = 12.sp)
                }
                selectedRow?.let { row ->
                    val key = LibraryKey.live(row)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { TvButton(stringResource(if (key in favorites) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                            { libraryVm.toggle(LibraryItem(key, row.title)) }, selected = key in favorites) }
                        item { TvButton(stringResource(R.string.guide_title), { guide = true }) }
                        item { TvButton(stringResource(R.string.ui_start_preview), {
                            vm.play(row) { owner.open(it, PlaybackMode.PREVIEW) }
                        }) }
                        if (preview) item { TvButton(stringResource(R.string.ui_close_preview), owner::closePreview) }
                    }
                }
                if (libraryError) {
                    Text(stringResource(R.string.ui_library_error), color = C.Secondary)
                    TvButton(stringResource(R.string.back), libraryVm::dismissError)
                }
                if (state.query.text.isNotEmpty()) Text(state.query.text, color = C.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.loading || state.filtering) Text(stringResource(R.string.catalog_loading), color = C.Secondary)
            if (state.failed) {
                Text(stringResource(R.string.catalog_read_error), color = C.Text)
                TvButton(stringResource(R.string.catalog_reload), vm::refresh)
            }
            if (!searching && !state.loading && !state.filtering && !state.failed && state.rows.isEmpty()) {
                Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                if (state.groupId != null) TvButton(stringResource(R.string.catalog_all), { vm.group(null) })
            }
            if (!searching && !state.loading && !state.filtering && state.rows.isNotEmpty()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wideLayout = maxWidth >= 620.dp
                val showInfo = wideLayout || preview
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    if (!preview || wideLayout) LazyColumn(Modifier.width(D.GroupWidth).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Text(stringResource(R.string.ui_groups), color = C.Secondary, fontSize = 12.sp) }
                        item {
                            TvButton(stringResource(R.string.catalog_all), { vm.group(null) },
                                Modifier.fillMaxWidth().openMenuOnLeft(openMenu), selected = state.groupId == null)
                        }
                        items(state.groups, key = { it.id }) { group ->
                            val name = group.name.ifBlank { stringResource(R.string.catalog_ungrouped) }
                            TvButton(name.take(80) + " (" + group.count + ")", { vm.group(group.id) },
                                Modifier.fillMaxWidth().openMenuOnLeft(openMenu), selected = state.groupId == group.id)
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
                        val target = remember(state.sourceId, state.revision, state.groupId, state.page, state.loading, state.query) {
                            state.focusedId ?: state.rows.firstOrNull()?.ref?.stableId
                        }
                        LaunchedEffect(state.sourceId, state.revision, state.groupId, state.page, state.loading, state.query) {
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
                            if (preview) {
                                ChannelPreview(owner, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                                Text(owner.launch?.info?.title.orEmpty(), color = C.Accent, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TvButton(stringResource(R.string.ui_fullscreen), owner::promote, Modifier.fillMaxWidth())
                            } else Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                .background(C.Background, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.ui_start_preview), color = C.Secondary, fontSize = 12.sp)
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
    Button(onClick = onClick, modifier = modifier.heightIn(min = 40.dp),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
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
