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
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.components.ContextTarget
import app.lunatv.player.ui.components.ContextAction
import app.lunatv.player.ui.components.ItemContextPanel
import app.lunatv.player.ui.components.contextPress
import app.lunatv.core.PlaylistListing
import app.lunatv.player.ui.components.returnFocus
import app.lunatv.player.ui.components.LocalLeftDrawer
import app.lunatv.player.ui.components.DrawerCategories
import app.lunatv.player.ui.components.DrawerCategory
import app.lunatv.player.ui.components.RegisterDrawerCategories
import app.lunatv.player.ui.components.openMenuOnLeft
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.player.ui.guide.GuideNowNextBlock
import app.lunatv.player.ui.guide.GuideMappingDialog
import app.lunatv.core.CatalogOrder
import app.lunatv.core.CatalogQuery
import app.lunatv.core.LibraryItem
import app.lunatv.core.LibraryKey
import app.lunatv.player.ui.library.LibraryViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.platform.LocalWindowInfo
import app.lunatv.core.PreviewMode
import kotlinx.coroutines.flow.map
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackOwner
import app.lunatv.player.playback.PlaybackMode
import app.lunatv.player.ui.player.ChannelPreview
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun CatalogScreen(owner: PlaybackOwner, onPlayback: (PlaybackLaunch) -> Unit, onManage: () -> Unit,
                           vm: CatalogViewModel = viewModel(), libraryVm: LibraryViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.lunatv.player.LunaApplication).graph.settings
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = app.lunatv.core.AppearancePreferences())
    val drawer = LocalLeftDrawer.current
    fun openGroups() { drawer?.groups() }
    val favoritesFlow = remember(libraryVm) { libraryVm.entries.map { rows ->
        rows.filter { it.favoriteAt != null }.map { it.item.key }.toSet()
    }.catch { emit(emptySet()) } }
    val favorites by favoritesFlow.collectAsStateWithLifecycle(initialValue = emptySet())
    val libraryError by libraryVm.error.collectAsStateWithLifecycle()
    val selectedRow = state.rows.firstOrNull { it.ref.stableId == state.focusedId } ?: state.rows.firstOrNull()
    DisposableEffect(vm, owner) { vm.activate(); onDispose { owner.closePreview(); vm.deactivate() } }
    var searching by remember(state.sourceId) { mutableStateOf(false) }
    var guide by remember(state.sourceId, state.revision, state.groupId, state.query) { mutableStateOf(false) }
    DisposableEffect(state.sourceId, state.revision, state.groupId, state.query, searching, guide) {
        onDispose { vm.cancelLaunch(); owner.closePreview() }
    }
    val preview = owner.mode == PlaybackMode.PREVIEW
    var contextTarget by remember(state.sourceId, state.revision, state.groupId, state.query) {
        mutableStateOf<ContextTarget<PlaylistListing>?>(null)
    }
    var mappingRow by remember(state.sourceId, state.revision) { mutableStateOf<PlaylistListing?>(null) }
    var mappingFocus by remember(state.sourceId, state.revision) { mutableStateOf<FocusRequester?>(null) }
    val mappingWindow = LocalWindowInfo.current
    LaunchedEffect(mappingRow, mappingFocus) {
        if (mappingRow == null) {
            val focus = mappingFocus ?: return@LaunchedEffect
            snapshotFlow { mappingWindow.isWindowFocused }.first { it }
            withFrameNanos {}
            runCatching { focus.requestFocus() }
            mappingFocus = null
        }
    }
    var focusedChannel by remember(state.sourceId, state.revision, state.groupId, state.query) { mutableStateOf<PlaylistListing?>(null) }
    var suppressAuto by remember(state.sourceId, state.revision, state.groupId, state.query) { mutableStateOf<String?>(null) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val autoRow = focusedChannel
    LaunchedEffect(autoRow?.ref, appearance.previewMode, appearance.previewDelayMs, windowFocused,
        searching, guide, drawer?.level, contextTarget != null, mappingRow != null, suppressAuto, state.loading, state.filtering) {
        if (appearance.previewMode != PreviewMode.AUTOMATIC || !windowFocused || searching || guide ||
            drawer?.level != null || contextTarget != null || mappingRow != null || state.loading || state.filtering ||
            autoRow == null || suppressAuto == autoRow.ref.stableId) return@LaunchedEffect
        if (owner.mode == PlaybackMode.PREVIEW && owner.launch?.liveTarget?.ref === autoRow.ref) return@LaunchedEffect
        delay(appearance.previewDelayMs.toLong())
        try {
            val launch = vm.prepare(autoRow) ?: return@LaunchedEffect
            if (owner.mode != PlaybackMode.FULLSCREEN && focusedChannel?.ref === autoRow.ref)
                owner.open(launch, PlaybackMode.PREVIEW)
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { /* optional preview must not break browsing */ }
    }
    fun stopPreview() {
        suppressAuto = focusedChannel?.ref?.stableId ?: state.focusedId
        vm.cancelLaunch()
        owner.closePreview()
    }
    LaunchedEffect(appearance.previewEnabled) {
        if (!appearance.previewEnabled) {
            vm.cancelLaunch()
            owner.closePreview()
        }
    }
    fun startPreview(row: PlaylistListing) {
        if (appearance.previewEnabled) { suppressAuto = row.ref.stableId; vm.play(row) { owner.open(it, PlaybackMode.PREVIEW) } }
    }
    val groupRows = state.groups.map { group -> DrawerCategory(group.id,
        group.name.ifBlank { stringResource(R.string.catalog_ungrouped) } + " (" + group.count + ")") }
    RegisterDrawerCategories(if (!guide && !searching && state.sources.isNotEmpty()) DrawerCategories(
        stringResource(R.string.ui_groups),
        listOf(DrawerCategory(null, stringResource(R.string.catalog_all))) + groupRows,
        state.groupId, { id -> if (id != state.groupId) vm.group(id) },
        loading = state.loading, failed = state.failed, retry = vm::refresh) else null)
    if (guide && state.rows.isNotEmpty() && !state.loading && !state.filtering) {
        val graph = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.lunatv.player.LunaApplication).graph
        val repository = remember(state.allRows, graph) {
            graph.guideRepository(state.allRows)
        }
        GuideScreen(state.allRows, state.focusedId, onClose = { guide = false },
            onWatch = { row -> vm.focus(row.ref.stableId); vm.play(row, onPlayback) }, repository = repository)
        return
    }
    BackHandler(enabled = preview || searching || state.query.text.isNotEmpty() || state.groupId != null) {
        when {
            preview -> stopPreview()
            searching -> searching = false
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
                    TvButton(state.groups.firstOrNull { it.id == state.groupId }?.name?.take(32) ?: stringResource(R.string.catalog_all), { openGroups() }, Modifier.openMenuOnLeft { openGroups() })
                    CompactAction("⌕", stringResource(R.string.ui_search), { searching = true }, selected = state.query.text.isNotEmpty())
                    CompactAction("⇅", stringResource(when (state.query.order) {
                        CatalogOrder.SOURCE -> R.string.ui_order_source
                        CatalogOrder.TITLE_ASC -> R.string.ui_order_asc
                        CatalogOrder.TITLE_DESC -> R.string.ui_order_desc
                    }), { vm.query(state.query.copy(order = CatalogOrder.entries[(state.query.order.ordinal + 1) % CatalogOrder.entries.size])) })
                    if (state.query.text.isNotEmpty()) CompactAction("×", stringResource(R.string.ui_clear), { vm.query(state.query.copy(text = "")) })
                    CompactAction("▦", stringResource(R.string.guide_title), { guide = true }, enabled = selectedRow != null)
                    Text(stringResource(R.string.ui_catalog_count, state.resultCount), color = C.Secondary, fontSize = 12.sp)
                }

                if (libraryError) {
                    Text(stringResource(R.string.ui_library_error), color = C.Secondary)
                    TvButton(stringResource(R.string.ui_clear), libraryVm::dismissError)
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
                val showInfo = appearance.previewEnabled && (wideLayout || preview)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val list = rememberLazyListState()
                        val focus = remember { FocusRequester() }
                        // A remembered target avoids moving focus while D-pad updates focusedId.
                        val target = remember(state.sourceId, state.revision, state.groupId, state.loading, state.query) {
                            state.focusedId ?: state.rows.firstOrNull()?.ref?.stableId
                        }
                        LaunchedEffect(state.sourceId, state.revision, state.groupId, state.loading, state.query) {
                            val position = state.allRows.indexOfFirst { it.ref.stableId == target }
                            if (position >= 0) {
                                list.scrollToItem(position)
                                repeat(10) {
                                    withFrameNanos { }
                                    if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
                                }
                            }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(state.allRows, key = { it.ref.stableId }) { channel ->
                                val title = channel.title.ifBlank {
                                    stringResource(R.string.catalog_channel, channel.ref.ordinal + 1)
                                }.take(160)
                                val label = channel.number?.takeIf { appearance.showChannelNumbers && it.isNotBlank() }?.take(12)?.let { "$it  $title" } ?: title
                                ChannelButton(label, channel, vm, appearance.showChannelLogos, LibraryKey.live(channel) in favorites, { vm.play(channel, onPlayback) },
                                    onContext = { node -> contextTarget = ContextTarget(channel, node) }, modifier =
                                    Modifier.fillMaxWidth().then(if (channel.ref.stableId == target)
                                        Modifier.focusRequester(focus) else Modifier)
                                        .openMenuOnLeft { openGroups() }
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                if (focusedChannel?.ref !== channel.ref && suppressAuto != channel.ref.stableId) suppressAuto = null
                                                focusedChannel = channel
                                                vm.focus(channel.ref.stableId)
                                            } else if (focusedChannel?.ref === channel.ref) focusedChannel = null
                                        }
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
                                val previewRef = owner.launch?.liveTarget?.ref
                                if (previewRef != null && previewRef.stableId != row.ref.stableId)
                                    GuideNowNextBlock(previewRef, compact = true)
                                TvButton(stringResource(R.string.ui_fullscreen), owner::promote, Modifier.fillMaxWidth())
                            } else Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                .background(C.Background, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.ui_start_preview), color = C.Secondary, fontSize = 12.sp)
                            }
                            Text(row.title.ifBlank { stringResource(R.string.catalog_channel, row.ref.ordinal + 1) },
                                color = C.Text, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(state.sources.firstOrNull { it.sourceId == row.ref.sourceId }?.name.orEmpty(),
                                color = C.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            GuideNowNextBlock(row.ref, showEmpty = true)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                item { TvButton(stringResource(R.string.ui_watch), { vm.play(row, onPlayback) }) }
                                if (!preview) item { CompactAction("▶", stringResource(R.string.ui_start_preview), { startPreview(row) }) }
                                if (preview) item { CompactAction("■", stringResource(R.string.ui_close_preview), ::stopPreview) }
                                val key = LibraryKey.live(row)
                                item { CompactAction(if (key in favorites) "★" else "☆",
                                    stringResource(if (key in favorites) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                                    { libraryVm.toggle(LibraryItem(key, row.title)) }, selected = key in favorites) }
                            }
                        }
                    }
                }
                }
            }
        }
    }
    val target = contextTarget
    val row = target?.item?.let { candidate -> state.allRows.firstOrNull { it.ref == candidate.ref } }
    ItemContextPanel(row?.let { channel -> channel.title.ifBlank { stringResource(R.string.catalog_channel, channel.ref.ordinal + 1) } },
        target?.focus, if (row == null) emptyList() else buildList {
            add(ContextAction(stringResource(R.string.ui_watch), { vm.play(row, onPlayback) }, false))
            if (appearance.previewEnabled) add(ContextAction(stringResource(R.string.ui_start_preview), { startPreview(row) }))
            if (preview) add(ContextAction(stringResource(R.string.ui_close_preview), ::stopPreview))
            val key = LibraryKey.live(row)
            add(ContextAction(stringResource(if (key in favorites) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                { libraryVm.toggle(LibraryItem(key, row.title)) }))
            add(ContextAction(stringResource(R.string.guide_title), { vm.focus(row.ref.stableId); guide = true }, false))
            add(ContextAction(stringResource(R.string.guide_mapping_title), { mappingFocus = target?.focus; mappingRow = row }, false))
        }, onClosed = { contextTarget = null })
    mappingRow?.let { channel -> GuideMappingDialog(channel) { mappingRow = null } }
}

@Composable
private fun ChannelButton(label: String, channel: app.lunatv.core.PlaylistListing, vm: CatalogViewModel, showLogo: Boolean, favorite: Boolean,
                          onClick: () -> Unit, onContext: (FocusRequester) -> Unit, modifier: Modifier) {
    val contextFocus = remember(channel.ref) { FocusRequester() }
    Button(onClick = onClick, modifier = modifier.focusRequester(contextFocus)
        .contextPress(onClick) { onContext(contextFocus) }.returnFocus().heightIn(min = 40.dp).lunaFocusFrame(),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        colors = lunaButtonColors(),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showLogo) ArtworkImage(channel.ref, Modifier.width(42.dp).height(30.dp), load = { vm.logo(channel.ref) }) {
                Text("TV", color = C.Secondary, fontSize = 10.sp)
            }
            Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (favorite) Text("★", color = C.Accent, fontSize = 13.sp)
        }
    }
}
