package app.lunatv.player.ui.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import app.lunatv.player.ui.components.CatalogSearch
import app.lunatv.player.ui.components.ContextTarget
import app.lunatv.player.ui.components.ContextAction
import app.lunatv.player.ui.components.ItemContextPanel
import app.lunatv.core.PlaylistListing
import app.lunatv.player.ui.components.LocalLeftDrawer
import app.lunatv.player.ui.components.DrawerCategories
import app.lunatv.player.ui.components.DrawerCategory
import app.lunatv.player.ui.components.RegisterDrawerCategories
import app.lunatv.player.ui.components.HideCompactNavigation
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.player.ui.guide.GuideMappingDialog
import app.lunatv.core.CatalogOrder
import app.lunatv.core.LibraryItem
import app.lunatv.core.LibraryKey
import app.lunatv.core.GuideProgramme
import app.lunatv.player.ui.guide.rememberArchiveBookmarkAction
import app.lunatv.player.ui.library.LibraryViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.lunatv.core.PlaylistRef
import app.lunatv.core.PreviewMode
import kotlinx.coroutines.flow.map
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackOwner
import app.lunatv.player.playback.PlaybackMode
import app.lunatv.player.ui.player.ChannelPreview
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C

private fun PlaylistRef?.sameChannel(other: PlaylistRef?): Boolean =
    this != null && other != null && sourceId == other.sourceId && generation == other.generation &&
        ordinal == other.ordinal && stableId == other.stableId

@Composable
internal fun CatalogScreen(owner: PlaybackOwner, onPlayback: (PlaybackLaunch) -> Unit, onManage: () -> Unit,
                           vm: CatalogViewModel = viewModel(), libraryVm: LibraryViewModel = viewModel(),
                           initialLive: PlaylistRef? = null, onInitialLiveConsumed: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    val graph = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.lunatv.player.LunaApplication).graph
    val settings = graph.settings
    LaunchedEffect(state.rows.isNotEmpty(), state.loading, state.filtering) {
        if (state.rows.isNotEmpty() && !state.loading && !state.filtering)
            graph.startup.channels(state.rows.size)
    }
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = app.lunatv.core.AppearancePreferences())
    val drawer = LocalLeftDrawer.current
    fun openGroups() { drawer?.groups() }
    val favoritesFlow = remember(graph) { graph.library.liveFavoriteKeys.catch { emit(emptySet()) } }
    val favorites by favoritesFlow.collectAsStateWithLifecycle(initialValue = emptySet())
    val libraryError by libraryVm.error.collectAsStateWithLifecycle()
    DisposableEffect(vm, owner) {
        if (initialLive != null) { vm.restore(initialLive); onInitialLiveConsumed() }
        vm.activate()
        onDispose { owner.closePreview(); vm.deactivate() }
    }
    var searching by remember(state.sourceId) { mutableStateOf(false) }
    var returnToNow by remember { mutableIntStateOf(0) }
    var refreshRequest by remember { mutableIntStateOf(0) }
    var guideTarget by remember(state.sourceId, state.revision, state.groupId, state.query) { mutableStateOf<ContextTarget<PlaylistListing>?>(null) }
    var guideRestore by remember { mutableStateOf<FocusRequester?>(null) }
    var confirmedPreview by remember(state.sourceId, state.revision, state.groupId, state.query, searching) {
        // A live session returned from fullscreen is already explicitly confirmed.
        mutableStateOf(owner.launch?.liveTarget?.ref?.takeIf { owner.mode == PlaybackMode.PREVIEW })
    }
    DisposableEffect(state.sourceId, state.revision, state.groupId, state.query, searching) {
        onDispose { vm.cancelLaunch(); owner.closePreview() }
    }
    val preview = owner.mode == PlaybackMode.PREVIEW
    val playingRef = owner.launch?.liveTarget?.ref
    LaunchedEffect(preview, playingRef, state.sources, state.sourceId, state.revision, state.loading, state.filtering, state.allRows) {
        // Never keep a returned session for an obsolete/removed catalog generation.
        if (preview && playingRef != null && !state.loading && !state.filtering &&
            (state.sources.none { it.sourceId == playingRef.sourceId && it.generation == playingRef.generation } ||
                (state.sourceId != null && (state.sourceId != playingRef.sourceId || state.revision != playingRef.generation)) ||
                state.allRows.none { it.ref.sameChannel(playingRef) })) {
            owner.closePreview()
            confirmedPreview = null
        }
    }
    var contextTarget by remember(state.sourceId, state.revision, state.groupId, state.query) {
        mutableStateOf<ContextTarget<PlaylistListing>?>(null)
    }
    var contextProgramme by remember(state.sourceId, state.revision, state.groupId, state.query) {
        mutableStateOf<GuideProgramme?>(null)
    }
    var mappingRow by remember(state.sourceId, state.revision) { mutableStateOf<PlaylistListing?>(null) }
    var mappingFocus by remember(state.sourceId, state.revision) { mutableStateOf<FocusRequester?>(null) }
    val mappingWindow = LocalWindowInfo.current
    LaunchedEffect(guideTarget, guideRestore) {
        if (guideTarget == null) {
            val focus = guideRestore ?: return@LaunchedEffect
            snapshotFlow { mappingWindow.isWindowFocused }.first { it }
            withFrameNanos {}
            runCatching { focus.requestFocus() }
            guideRestore = null
        }
    }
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
        searching, drawer?.level, contextTarget != null, mappingRow != null, guideTarget != null, suppressAuto, state.loading, state.filtering) {
        if (appearance.previewMode != PreviewMode.AUTOMATIC || !windowFocused || searching ||
            drawer?.level != null || contextTarget != null || mappingRow != null || guideTarget != null || state.loading || state.filtering ||
            autoRow == null || suppressAuto == autoRow.ref.stableId) return@LaunchedEffect
        if (owner.mode == PlaybackMode.PREVIEW && owner.launch?.liveTarget?.ref.sameChannel(autoRow.ref)) return@LaunchedEffect
        delay(appearance.previewDelayMs.toLong())
        try {
            val launch = vm.prepare(autoRow) ?: return@LaunchedEffect
            if (owner.mode != PlaybackMode.FULLSCREEN && focusedChannel?.ref === autoRow.ref)
                owner.open(launch, PlaybackMode.PREVIEW)
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { /* optional preview must not break browsing */ }
    }
    fun stopPreview() {
        confirmedPreview = null
        suppressAuto = focusedChannel?.ref?.stableId ?: state.focusedId
        vm.cancelLaunch()
        owner.closePreview()
    }
    LaunchedEffect(appearance.previewEnabled) {
        if (!appearance.previewEnabled) {
            confirmedPreview = null
            vm.cancelLaunch()
            owner.closePreview()
        }
    }
    fun startPreview(row: PlaylistListing) {
        if (appearance.previewEnabled) {
            confirmedPreview = row.ref
            suppressAuto = row.ref.stableId
            vm.play(row) { owner.open(it, PlaybackMode.PREVIEW) }
        }
    }
    fun confirmLive(row: PlaylistListing) {
        vm.focus(row.ref)
        val samePreview = owner.mode == PlaybackMode.PREVIEW && owner.launch?.liveTarget?.ref.sameChannel(row.ref)
        if (!appearance.previewEnabled || confirmedPreview.sameChannel(row.ref)) {
            confirmedPreview = null
            if (samePreview) { vm.cancelLaunch(); owner.promote() }
            else vm.play(row, onPlayback)
        } else {
            // Explicit first OK even if automatic preview is already playing.
            confirmedPreview = row.ref
            suppressAuto = row.ref.stableId
            if (!samePreview) vm.play(row) { owner.open(it, PlaybackMode.PREVIEW) }
        }
    }
    val groupRows = state.groups.map { group -> DrawerCategory(group.id,
        group.name.ifBlank { stringResource(R.string.catalog_ungrouped) } + " (" + group.count + ")") }
    RegisterDrawerCategories(if (!searching && state.sources.isNotEmpty()) DrawerCategories(
        stringResource(R.string.ui_groups),
        listOf(DrawerCategory(null, stringResource(R.string.catalog_all))) + groupRows,
        state.groupId, { id -> if (id != state.groupId) vm.group(id) },
        loading = state.loading, failed = state.failed, retry = vm::refresh,
        sources = listOf(DrawerCategory(null, stringResource(R.string.catalog_all_playlists))) + state.sources.map { DrawerCategory(it.sourceId, it.name) },
        selectedSource = state.sourceId, onSourceSelect = vm::source) else null)
    HideCompactNavigation(searching || contextTarget != null || mappingRow != null || guideTarget != null)
    // An ordinary filtered/preview catalogue is still the root: Back opens
    // main navigation without clearing its category or stopping the preview.
    BackHandler(enabled = searching && drawer?.level == null) { searching = false }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.sourcesLoaded) {
            Text(stringResource(R.string.catalog_loading), color = C.Secondary)
        } else if (state.sources.isEmpty()) {
            Text(stringResource(R.string.catalog_empty), color = C.Secondary, fontSize = 17.sp)
            TvButton(stringResource(R.string.playlists), onManage)
        } else {
            if (searching) {
                CatalogSearch(state.query.text, onApply = { vm.query(state.query.copy(text = it)); searching = false },
                    onCancel = { searching = false })
            }
            if (libraryError) {
                Text(stringResource(R.string.ui_library_error), color = C.Secondary)
                TvButton(stringResource(R.string.ui_clear), libraryVm::dismissError)
            }
            if (state.loading || state.filtering) Text(stringResource(R.string.catalog_loading), color = C.Secondary)
            if (state.failed) {
                Text(stringResource(R.string.catalog_read_error), color = C.Text)
                TvButton(stringResource(R.string.catalog_reload), vm::refresh)
            }
            if (!searching && !state.loading && !state.filtering && !state.failed && state.rows.isEmpty()) {
                Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                if (state.groupId != null) TvButton(stringResource(R.string.catalog_all), { vm.group(null) })
                if (state.query.text.isNotEmpty()) TvButton(stringResource(R.string.ui_clear), { vm.query(state.query.copy(text = "")) })
                // Recovery controls only when there are no programme cells to focus.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { TvButton(stringResource(R.string.catalog_all_playlists), { vm.source(null) }, selected = state.sourceId == null) }
                    items(state.sources, key = { it.sourceId }) { source ->
                        TvButton(source.name.take(40), { vm.source(source.sourceId) }, selected = source.sourceId == state.sourceId)
                    }
                    item { TvButton(stringResource(R.string.playlists), onManage) }
                }
            }
            if (!searching && !state.loading && !state.filtering && state.rows.isNotEmpty()) {
                val repository = remember(state.allRows, graph) { graph.guideRepository(state.allRows) }
                val initial = remember(state.sourceId, state.revision, state.groupId, state.query) {
                    val playing = owner.launch?.liveTarget?.ref?.takeIf { owner.mode == PlaybackMode.PREVIEW }
                    playing?.let { ref -> state.allRows.firstOrNull { it.ref.sameChannel(ref) }?.ref?.stableId }
                        ?: state.focusedId
                }
                key(state.sourceId, state.revision, state.groupId, state.query) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        GuideScreen(state.allRows, initial, onClose = {}, embedded = true,
                            onWatch = ::confirmLive, repository = repository, onGroups = ::openGroups,
                            showNumbers = appearance.showChannelNumbers, showLogos = appearance.showChannelLogos,
                            isFavorite = { LibraryKey.live(it) in favorites },
                            onChannelFocus = { row ->
                                if (row != null) {
                                    if (confirmedPreview != null && !confirmedPreview.sameChannel(row.ref)) {
                                        confirmedPreview = null
                                        vm.cancelLaunch()
                                    }
                                    if (focusedChannel?.ref !== row.ref && suppressAuto != row.ref.stableId) suppressAuto = null
                                    vm.focus(row.ref)
                                }
                                focusedChannel = row
                            },
                            onBookmarkContext = { row, programme, focus ->
                                contextProgramme = programme
                                contextTarget = ContextTarget(row, focus)
                            },
                            preview = if (appearance.previewEnabled) ({
                                if (preview) ChannelPreview(owner, Modifier.fillMaxSize())
                                else Box(Modifier.fillMaxSize().background(C.Background, RoundedCornerShape(6.dp)),
                                    contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.ui_start_preview), color = C.Secondary, fontSize = 12.sp)
                                }
                            }) else null,
                            sourceLabel = state.groups.firstOrNull { it.id == state.groupId }?.name.orEmpty(),
                            returnToNow = returnToNow, refreshRequest = refreshRequest)
                    }
                }
            }
        }
    }
    val target = contextTarget
    val row = target?.item?.let { candidate -> state.allRows.firstOrNull { it.ref == candidate.ref } }
    val archiveAction = rememberArchiveBookmarkAction(graph.catalogReader, graph.library, row, contextProgramme.takeIf { target != null }, libraryVm)
    ItemContextPanel(row?.let { channel -> channel.title.ifBlank { stringResource(R.string.catalog_channel, channel.ref.ordinal + 1) } },
        target?.focus, if (row == null) emptyList() else buildList {
            add(ContextAction(stringResource(R.string.ui_watch), { vm.play(row, onPlayback) }, false))
            if (appearance.previewEnabled) add(ContextAction(stringResource(R.string.ui_start_preview), { startPreview(row) }))
            if (preview) add(ContextAction(stringResource(R.string.ui_close_preview), ::stopPreview))
            val key = LibraryKey.live(row)
            add(ContextAction(stringResource(R.string.nav_tv) + ": " +
                stringResource(if (key in favorites) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                { libraryVm.toggle(LibraryItem(key, row.title)) }))
            archiveAction?.let { add(it) }
            add(ContextAction(stringResource(R.string.guide_title), {
                target?.let { guideRestore = it.focus; guideTarget = it }
            }, false))
            add(ContextAction(stringResource(R.string.guide_mapping_title), { mappingFocus = target?.focus; mappingRow = row }, false))
            add(ContextAction(stringResource(R.string.guide_now), { returnToNow++ }, false))
            add(ContextAction(stringResource(R.string.ui_groups), ::openGroups))
            add(ContextAction(stringResource(R.string.ui_search), { searching = true }, false))
            if (state.query.text.isNotEmpty()) add(ContextAction(stringResource(R.string.ui_clear), { vm.query(state.query.copy(text = "")) }, false))
            val orderLabel = stringResource(when (state.query.order) {
                CatalogOrder.SOURCE -> R.string.ui_order_source
                CatalogOrder.TITLE_ASC -> R.string.ui_order_asc
                CatalogOrder.TITLE_DESC -> R.string.ui_order_desc
            })
            add(ContextAction("⇅  " + orderLabel, {
                vm.query(state.query.copy(order = CatalogOrder.entries[(state.query.order.ordinal + 1) % CatalogOrder.entries.size]))
            }, false))
            add(ContextAction(stringResource(R.string.guide_refresh), { refreshRequest++ }))
        }, onClosed = { contextTarget = null; contextProgramme = null })
    mappingRow?.let { channel -> GuideMappingDialog(channel) { mappingRow = null } }
    guideTarget?.let { target ->
        val graph = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.lunatv.player.LunaApplication).graph
        val rows = state.allRows
        val repository = remember(graph, rows) { graph.guideRepository(rows) }
        Dialog(onDismissRequest = { guideTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().padding(12.dp).background(C.Background).padding(12.dp)) {
                var bookmarkTarget by remember { mutableStateOf<ContextTarget<PlaylistListing>?>(null) }
                var bookmarkProgramme by remember { mutableStateOf<GuideProgramme?>(null) }
                GuideScreen(rows, target.item.ref.stableId, onClose = { guideTarget = null },
                    onWatch = { row ->
                        guideTarget = null
                        guideRestore = null
                        vm.focus(row.ref)
                        vm.play(row, onPlayback)
                    }, repository = repository, showNumbers = appearance.showChannelNumbers,
                    showLogos = appearance.showChannelLogos, isFavorite = { LibraryKey.live(it) in favorites },
                    sourceLabel = state.sources.firstOrNull { it.sourceId == state.sourceId }?.name ?: stringResource(R.string.catalog_all_playlists),
                    onBookmarkContext = { row, programme, focus ->
                        bookmarkProgramme = programme
                        bookmarkTarget = ContextTarget(row, focus)
                    })
                val selected = bookmarkTarget
                val channel = selected?.item
                val archive = rememberArchiveBookmarkAction(graph.catalogReader, graph.library, channel, bookmarkProgramme.takeIf { selected != null }, libraryVm)
                ItemContextPanel(channel?.title, selected?.focus, if (channel == null) emptyList() else buildList {
                    val key = LibraryKey.live(channel)
                    add(ContextAction(stringResource(R.string.nav_tv) + ": " +
                        stringResource(if (key in favorites) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                        { libraryVm.toggle(LibraryItem(key, channel.title)) }))
                    archive?.let { add(it) }
                }, onClosed = { bookmarkTarget = null; bookmarkProgramme = null })
            }
        }
    }
}

