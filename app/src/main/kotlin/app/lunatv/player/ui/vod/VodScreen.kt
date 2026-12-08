package app.lunatv.player.ui.vod

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.components.ContextTarget
import app.lunatv.player.ui.components.ContextAction
import app.lunatv.player.ui.components.ItemContextPanel
import app.lunatv.player.ui.components.contextPress
import app.lunatv.player.ui.components.returnFocus
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.components.RemoteArtwork
import app.lunatv.player.ui.components.CatalogSearch
import app.lunatv.player.ui.components.LocalLeftDrawer
import app.lunatv.player.ui.components.DrawerCategories
import app.lunatv.player.ui.components.DrawerCategory
import app.lunatv.player.ui.components.RegisterDrawerCategories
import app.lunatv.player.ui.components.SidePanel
import androidx.compose.foundation.lazy.rememberLazyListState
import app.lunatv.player.ui.components.openMenuOnLeft
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.LunaApplication
import app.lunatv.player.data.XtreamMovieRepository
import app.lunatv.player.data.XtreamSeriesRepository
import app.lunatv.player.data.messageRes
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackInfo
import app.lunatv.player.playback.PlaybackRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.ContentScale
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun VodScreen(section: Section, onManage: () -> Unit, onPlayback: (PlaybackLaunch) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    var demo by rememberSaveable(section) { mutableStateOf(false) }
    val kind = if (section == Section.SERIES) MediaKind.SERIES else MediaKind.MOVIE
    val memory = LocalVodBrowseMemory.current
    val sourceFlow = if (kind == MediaKind.SERIES) graph.sources.seriesSources else graph.sources.movieSources
    val loaded by sourceFlow.collectAsStateWithLifecycle(initialValue = null)
    var selectedId by rememberSaveable(section) { mutableStateOf<String?>("") }
    val drawer = LocalLeftDrawer.current
    val sources = loaded
    if (sources == null) {
        Text(stringResource(R.string.ui_loading), color = C.Secondary)
        return
    }
    val activeId = if (selectedId == null) null else
        sources.firstOrNull { it.id == selectedId }?.id ?: sources.firstOrNull()?.id
    LaunchedEffect(kind, sources, activeId) {
        if (kind == MediaKind.SERIES) memory?.pruneSeries(sources) else memory?.pruneMovies(sources)
        if (activeId != null || sources.isEmpty()) memory?.clearAll(kind)
        if (selectedId != null && activeId != null && selectedId != activeId) selectedId = activeId
    }
    val selectedSource = sources.firstOrNull { it.id == activeId }
    if (sources.isNotEmpty()) {
        val repository: PlayableVodRepository = remember(sources, activeId, memory, kind) {
            if (selectedSource == null) {
                memory?.all(sources, kind, graph.sources) ?: CombinedVodRepository(sources.map { source ->
                    if (kind == MediaKind.SERIES) XtreamSeriesRepository(source, graph.sources)
                    else XtreamMovieRepository(source, graph.sources)
                }, allRevision(sources))
            } else if (kind == MediaKind.SERIES)
                memory?.series(selectedSource, graph.sources) ?: XtreamSeriesRepository(selectedSource, graph.sources)
            else memory?.movies(selectedSource, graph.sources) ?: XtreamMovieRepository(selectedSource, graph.sources)
        }
        val scope = rememberCoroutineScope()
        var opening by remember(repository) { mutableStateOf(false) }
        var failed by remember(repository) { mutableStateOf(false) }
        var playbackJob by remember(repository) { mutableStateOf<Job?>(null) }
        DisposableEffect(repository) { onDispose { playbackJob?.cancel() } }
        val allLabel = stringResource(R.string.catalog_all_playlists)
        val playlistLabel = selectedSource?.name ?: allLabel
        val sourceRows = listOf(DrawerCategory(null, allLabel)) + sources.map { DrawerCategory(it.id, it.name) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 13.sp)
            if (opening) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 13.sp)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                VodCatalog(repository, kind, onExit = { drawer?.main() },
                    browseRevision = selectedSource?.revision ?: allRevision(sources),
                    playlistLabel = playlistLabel, sourceRows = sourceRows, selectedSourceId = activeId,
                    onSourceSelect = { id ->
                        if (id != activeId) {
                            playbackJob?.cancel()
                            selectedId = id
                        }
                    }, onPlay = { key ->
                        val source = sources.firstOrNull { it.id == key.sourceId }
                        if (!opening && source != null && key.sourceId in repository.sourceIds) {
                            opening = true
                            failed = false
                            playbackJob = scope.launch {
                                try {
                                    val item = repository.details(key)
                                    val history = graph.library.entries.first().firstOrNull { it.item.key == LibraryKey.vod(key) }
                                    val prefs = graph.settings.playback.first()
                                    if (kind == MediaKind.SERIES) graph.sources.checkSeriesSource(source)
                                    else graph.sources.checkMovieSource(source)
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    onPlayback(PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, history?.progress?.resumeMs ?: 0L) {
                                        repository.resolve(key)
                                    }, prefs, PlaybackInfo(item.title, source.name), LibraryItem(LibraryKey.vod(key), item.title)))
                                } catch (e: CancellationException) { throw e }
                                  catch (_: Exception) { failed = true }
                                finally { opening = false }
                            }
                        }
                    })
            }
        }
    } else if (debug && demo) {
        val repository = remember(context) { DemoVodRepository(context) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ui_demo_banner), color = C.Accent, fontSize = 13.sp)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                VodCatalog(repository, kind, onExit = { memory?.clear(repository.sourceId, kind); demo = false })
            }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sources.isNotEmpty()) {
                item { Text(stringResource(R.string.choose_source), color = C.Text, fontSize = 18.sp) }
                items(sources, key = { it.id }) { source -> TvButton(source.name, { selectedId = source.id }) }
            } else item {
                Text(stringResource(R.string.ui_vod_pending), color = C.Secondary, fontSize = 16.sp)
            }
            item { TvButton(stringResource(R.string.playlists), onManage) }
            if (debug) item { TvButton(stringResource(R.string.ui_demo_open), { demo = true }) }
        }
    }
}

/** Source-independent browser. The repository, not Compose, owns catalog content. */
@Composable
internal fun VodCatalog(repository: VodCatalogRepository, kind: MediaKind, onExit: () -> Unit,
                        onPlay: ((VodKey) -> Unit)? = null, browseRevision: String = "",
                        playlistLabel: String = "", sourceRows: List<DrawerCategory> = emptyList(),
                        selectedSourceId: String? = null, onSourceSelect: ((String?) -> Unit)? = null) {
    val drawer = LocalLeftDrawer.current
    val categoriesOpen = drawer?.level != null
    fun openCategories() { drawer?.groups() }
    val memory = LocalVodBrowseMemory.current
    val session = remember(memory, repository.sourceId, kind, browseRevision) { memory?.session(repository.sourceId, kind, browseRevision) ?: VodBrowseSession() }
    var category by session::category
    var query by session::query
    var searching by remember(repository, kind) { mutableStateOf(false) }
    var yearPicker by remember(repository, kind) { mutableStateOf(false) }
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = AppearancePreferences())
    val columns = appearance.posterColumns
    val viewport = remember(session, category, query) { session.view(category, query) }
    var feed by viewport::feed
    var fetching by remember(repository, kind, category, query) { mutableStateOf(false) }
    var failed by remember(repository, kind, category, query) { mutableStateOf(false) }
    var request by remember(repository, kind, category, query) { mutableIntStateOf(0) }
    val grid = viewport.grid
    var focused by viewport::focused
    DisposableEffect(session) { onDispose { session.trim() } }
    var revision by remember(repository, kind) { mutableIntStateOf(0) }
    var selected by session::selected
    var restore by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    var contextTarget by remember(repository, kind, category, query) { mutableStateOf<ContextTarget<VodItem>?>(null) }
    val categoryLoad = loadVod(repository, kind, revision) { repository.categories(kind) }
    LaunchedEffect(repository, kind, category, query, request) {
        if (!feed.hasMore || (feed.started && request == 0)) return@LaunchedEffect
        fetching = true
        failed = false
        try {
            val cursor = feed.next
            val page = withContext(Dispatchers.IO) {
                VodPagePolicy.catalog(repository.sourceIds, kind, repository.queryPage(kind, category, query, cursor))
            }
            feed = feed.append(cursor, page)
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { failed = true }
        finally { fetching = false }
    }

    fun back() {
        if (selected != null) { restore = selected; selected = null }
        else if (searching) searching = false
        else if (yearPicker) yearPicker = false
        else if (query != VodQuery()) { query = VodQuery(); restore = null }
        else if (category != null) { category = null; restore = null }
        else onExit()
    }
    BackHandler { back() }
    val key = selected
    val categoryRows = when (categoryLoad) {
        is VodLoad.Ready -> categoryLoad.data.distinctBy { it.id }
        else -> emptyList()
    }
    RegisterDrawerCategories(if (key == null && !searching && !yearPicker) DrawerCategories(
        stringResource(R.string.ui_categories),
        listOf(DrawerCategory(null, stringResource(R.string.ui_all))) + categoryRows.map { DrawerCategory(it.id, it.title) },
        category, { id -> if (category != id) { category = id; restore = null } },
        loading = categoryLoad == VodLoad.Loading, failed = categoryLoad == VodLoad.Failed, retry = { revision++ },
        sources = sourceRows, selectedSource = selectedSourceId, onSourceSelect = onSourceSelect)
        else null)
    if (key != null) {
        VodDetails(repository, key, onPlay)
        return
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {

        if (searching) {
            CatalogSearch(query.text, onApply = { query = query.copy(text = it); restore = null; searching = false },
                onCancel = { searching = false })
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (repository.supportedOrders.size > 1) item {
                    val orders = VodOrder.entries.filter { it in repository.supportedOrders }
                    CompactAction("⇅", stringResource(when (query.order) {
                        VodOrder.SOURCE -> R.string.ui_order_source
                        VodOrder.TITLE_ASC -> R.string.ui_order_asc
                        VodOrder.TITLE_DESC -> R.string.ui_order_desc
                        VodOrder.YEAR_DESC -> R.string.ui_order_year
                        VodOrder.RATING_DESC -> R.string.ui_order_rating
                    }), { query = query.copy(order = orders[(orders.indexOf(query.order) + 1) % orders.size]); restore = null })
                }
                if (repository.supportsYearFilter) item {
                    TvButton(query.year?.toString() ?: stringResource(R.string.ui_year), {
                        searching = false; yearPicker = true
                    }, selected = query.year != null)
                }
                if (query != VodQuery()) item {
                    CompactAction("×", stringResource(R.string.ui_clear), {
                        query = VodQuery(); restore = null; searching = false
                    })
                }
            }
        } else if (yearPicker) {
            YearFilter(query.year, onApply = { query = query.copy(year = it); restore = null; yearPicker = false },
                onCancel = { yearPicker = false })
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(playlistLabel.ifBlank { stringResource(R.string.ui_categories) },
                    { openCategories() }, Modifier.weight(1f, fill = false)
                        .openMenuOnLeft { openCategories() }.testTag("vod_playlist_name"))
                Spacer(Modifier.weight(1f))
                if (repository.supportsSearch) TvButton(stringResource(R.string.ui_search),
                    { searching = true }, Modifier.widthIn(min = 132.dp).testTag("vod_search"),
                    selected = query != VodQuery())
            }
        }
        if (!searching && !yearPicker) Box(Modifier.weight(1f).fillMaxWidth()) {
            if (feed.items.isEmpty()) {
                when {
                    failed -> RetryVod { request++ }
                    fetching || !feed.started -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
                    else -> Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                }
            } else Column(Modifier.fillMaxSize()) {
                VodGrid(feed.items, focused ?: restore, grid, appearance, Modifier.weight(1f),
                    onFocus = { focused = it }, onSelect = { selected = it; restore = it },
                    onCategories = { openCategories() }, onContext = { contextTarget = it },
                    allowTmdbArtwork = repository.supportsTmdb && !categoriesOpen && contextTarget == null,
                    restoreFocusAllowed = !categoriesOpen && contextTarget == null)
                if (failed) RetryVod { request++ }
                else if (fetching) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 12.sp)
                LaunchedEffect(grid, feed.items.size, feed.hasMore, fetching, failed, categoriesOpen, contextTarget != null) {
                    if (feed.hasMore && !fetching && !failed && !categoriesOpen && contextTarget == null) {
                        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                            .first { last -> last >= 0 && last >= feed.items.lastIndex - columns * 2 }
                        request++
                    }
                }
            }
        }
    }
    val target = contextTarget
    val item = target?.item
    ItemContextPanel(item?.title, target?.focus, if (item == null) emptyList() else buildList {
        add(ContextAction(stringResource(R.string.remote_information), {
            selected = item.key; restore = item.key
        }, false))
        if (item.key.kind == MediaKind.MOVIE && onPlay != null)
            add(ContextAction(stringResource(R.string.ui_watch), { onPlay.invoke(item.key) }, false))
        item.year?.takeIf { repository.supportsYearFilter && query.year != it }?.let { year ->
            add(ContextAction(stringResource(R.string.ui_context_year, year), {
                query = query.copy(year = year); restore = null
            }, false))
        }
    }, onClosed = { contextTarget = null })
}

@Composable
private fun RetryVod(retry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_load_failed), color = C.Secondary)
        TvButton(stringResource(R.string.catalog_reload), retry)
    }
}

@Composable
private fun VodGrid(rows: List<VodItem>, restore: VodKey?, grid: androidx.compose.foundation.lazy.grid.LazyGridState,
                    appearance: AppearancePreferences, modifier: Modifier, onFocus: (VodKey) -> Unit,
                    onSelect: (VodKey) -> Unit, onCategories: () -> Unit, onContext: (ContextTarget<VodItem>) -> Unit,
                    allowTmdbArtwork: Boolean, restoreFocusAllowed: Boolean) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.tmdb.preferences.collectAsStateWithLifecycle(initialValue = null)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].toLanguageTag()
    val active = prefs?.takeIf { it.active && allowTmdbArtwork }
    val artwork = remember(grid, active, locale) { mutableStateMapOf<VodKey, VisibleVodArtwork?>() }
    val latestFocus by rememberUpdatedState(restore)

    // Read only layout-visible rows. One request at a time; a new viewport cancels
    // pending work and drops non-visible results, independently of the 10 min API cache.
    LaunchedEffect(grid, rows, active, locale) {
        val expected = active ?: return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.map { it.index to it.key } }
            .collectLatest { visible ->
                val window = visibleVodArtworkRows(rows, visible, latestFocus)
                val keys = window.mapTo(hashSetOf()) { it.key }
                artwork.keys.toList().filterNot { it in keys }.forEach { artwork.remove(it) }
                delay(180)
                for (item in window) {
                    if (artwork.containsKey(item.key)) continue
                    val result = graph.tmdb.lookup(item, expected, locale)
                    artwork[item.key] = result.metadata?.let { VisibleVodArtwork(it.poster, it.backdrop) }
                    if (result.status != TmdbStatus.NO_ID) delay(125)
                }
            }
    }
    var backdropKey by remember(grid, active) { mutableStateOf<VodKey?>(null) }
    LaunchedEffect(restore, active) {
        backdropKey = null
        if (active != null && restore != null) {
            delay(300)
            backdropKey = restore
        }
    }
    val backdropItem by remember(grid, rows, backdropKey) {
        derivedStateOf {
            val current = backdropKey
            if (current == null) null else grid.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key == vodGridKey(current) }
                ?.let { rows.getOrNull(it.index) }?.takeIf { it.key == current }
        }
    }
    val focus = remember { FocusRequester() }
    val target = rows.firstOrNull { it.key == restore }?.key ?: rows.first().key
    Box(modifier.fillMaxWidth()) {
        val selected = backdropItem
        if (active != null && selected != null) {
            val urls = listOf(artwork[selected.key]?.backdrop, selected.enrichment?.backdrop, selected.providerMetadata.backdrop)
            if (urls.any { it != null }) {
                RemoteArtwork("vod:${selected.key.sourceId}", urls, 1024, Modifier.matchParentSize(), ContentScale.Crop)
                Box(Modifier.matchParentSize().background(C.Background.copy(alpha = 0.78f)))
            }
        }
        LazyVerticalGrid(columns = GridCells.Fixed(appearance.posterColumns), modifier = Modifier.fillMaxSize(),
            state = grid, horizontalArrangement = Arrangement.spacedBy(D.CardGap),
            verticalArrangement = Arrangement.spacedBy(D.CardGap), contentPadding = PaddingValues(4.dp)) {
            items(rows, key = { vodGridKey(it.key) }) { item ->
                PosterCard(item, (if (item.key == target) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged { if (it.isFocused) onFocus(item.key) }
                    .onPreviewKeyEvent { event ->
                        val leftEdge = event.key == Key.DirectionLeft &&
                            grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == vodGridKey(item.key) }?.column == 0
                        if (leftEdge && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onCategories()
                        leftEdge
                    }, appearance, onContext, posterOverride = artwork[item.key]?.poster) { onSelect(item.key) }
            }
        }
    }
    LaunchedEffect(grid, restoreFocusAllowed) {
        if (!restoreFocusAllowed) return@LaunchedEffect
        val index = rows.indexOfFirst { it.key == target }
        if (index >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
        repeat(10) {
            withFrameNanos { }
            if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

@Composable
private fun PosterCard(item: VodItem, modifier: Modifier, appearance: AppearancePreferences,
                       onContext: (ContextTarget<VodItem>) -> Unit, posterOverride: String? = null, onClick: () -> Unit) {
    val contextFocus = remember(item.key) { FocusRequester() }
    Button(onClick = onClick, modifier = modifier.focusRequester(contextFocus).contextPress(onClick) { onContext(ContextTarget(item, contextFocus)) }
        .returnFocus().fillMaxWidth().lunaFocusFrame(D.PosterShape).testTag("vod_" + item.key.mediaId),
        shape = ButtonDefaults.shape(shape = D.PosterShape),
        colors = lunaButtonColors(),
        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(5.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            VodPoster(item, Modifier.fillMaxWidth().aspectRatio(2f / 3f), posterOverride)
            Text(item.title, modifier = Modifier.height(34.dp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
            val facts = listOfNotNull(item.year?.takeIf { appearance.showYear }?.toString(),
                item.rating?.takeIf { appearance.showRating }?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let {
                    "★ " + java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(it)
                })
            if (appearance.showYear || appearance.showRating)
                Text(facts.joinToString(" · "), color = C.Secondary, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun VodPoster(item: VodItem, modifier: Modifier, posterOverride: String? = null) {
    RemoteArtwork("vod:${item.key.sourceId}", listOf(posterOverride, item.enrichment?.poster, item.providerMetadata.poster),
        512, modifier, ContentScale.Crop) {
        Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 12.sp)
    }
}

@Composable
private fun VodDetails(repository: VodCatalogRepository, key: VodKey, onPlay: ((VodKey) -> Unit)?) {
    var revision by remember(repository, key) { mutableIntStateOf(0) }
    val load = loadVod(repository, key, revision) { VodPagePolicy.details(key, repository.details(key)) }
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val tmdb by graph.tmdb.preferences.collectAsStateWithLifecycle(initialValue = null)
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val locale = configuration.locales[0].toLanguageTag()
    val providerItem = (load as? VodLoad.Ready)?.data
    val metadata = loadVod(providerItem, tmdb, locale) {
        val prefs = tmdb
        if (providerItem != null && prefs != null && prefs.active && repository.supportsTmdb)
            graph.tmdb.lookup(providerItem, prefs, locale)
        else null
    }
    val first = remember(key) { FocusRequester() }
    val seasonFocus = remember(key) { FocusRequester() }
    var seasonsReady by remember(key) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (load) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> RetryVod { revision++ }
            is VodLoad.Ready -> {
                val tmdbResult = (metadata as? VodLoad.Ready)?.data
                val item = load.data.copy(enrichment = tmdbResult?.metadata ?: load.data.enrichment)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        VodHero(item, onPlay, Modifier.focusRequester(first).focusProperties {
                            down = if (seasonsReady) seasonFocus else FocusRequester.Default
                        })
                        if (tmdb?.active == true && repository.supportsTmdb) {
                            val label = when (metadata) {
                                VodLoad.Loading -> R.string.tmdb_checking
                                VodLoad.Failed -> R.string.tmdb_invalid_response
                                is VodLoad.Ready -> tmdbResult?.status?.messageRes() ?: R.string.tmdb_not_checked
                            }
                            Text(stringResource(label), color = C.Secondary, fontSize = 12.sp)
                        }
                        LaunchedEffect(key) {
                            repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
                        }
                    }
                    if (key.kind == MediaKind.SERIES) item {
                        EpisodeBrowser(repository, key, onPlay, first, seasonFocus) { seasonsReady = it }
                    }
                    val cast = item.enrichment?.cast?.takeIf { it.isNotEmpty() } ?: item.providerMetadata.cast
                    if (cast.isNotEmpty()) item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.ui_cast), color = C.Text, fontSize = 19.sp)
                            Text(cast.joinToString(" · "), color = C.Secondary, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VodHero(item: VodItem, onPlay: ((VodKey) -> Unit)?, modifier: Modifier = Modifier) {
    val movie = item.key.kind == MediaKind.MOVIE
    Box(modifier.returnFocus().fillMaxWidth().lunaFocusFrame(D.PosterShape).focusable()
        .background(C.Background, D.PosterShape)) {
        if (item.backdrop != null) {
            RemoteArtwork("vod:${item.key.sourceId}", listOf(item.enrichment?.backdrop, item.providerMetadata.backdrop),
                1024, Modifier.matchParentSize(), ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                listOf(C.Background, C.Background.copy(alpha = 0.94f), C.Background.copy(alpha = 0.72f)))))
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            VodPoster(item, Modifier.width(if (movie) 150.dp else 84.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, color = C.Text, fontSize = 26.sp)
                val original = item.enrichment?.originalTitle ?: item.providerMetadata.originalTitle
                if (!original.isNullOrBlank() && original != item.title)
                    Text(original, color = C.Secondary, fontSize = 13.sp)
                val facts = listOfNotNull(item.year?.toString(),
                    (item.enrichment?.runtimeMinutes ?: item.providerMetadata.runtimeMinutes)?.takeIf { it > 0 }?.let {
                        stringResource(R.string.ui_runtime, it)
                    }, item.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let {
                        stringResource(R.string.ui_rating, it)
                    })
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent, fontSize = 14.sp)
                val genres = item.enrichment?.genres?.takeIf { it.isNotEmpty() } ?: item.providerMetadata.genres
                if (genres.isNotEmpty()) Text(genres.joinToString(" · "), color = C.Secondary, fontSize = 13.sp)
                Text(item.overview ?: stringResource(R.string.ui_no_description), color = C.Text, fontSize = 15.sp)
                if (movie) TvButton(stringResource(R.string.ui_watch), { onPlay?.invoke(item.key) }, enabled = onPlay != null)
            }
        }
    }
}

@Composable
private fun EpisodeBrowser(repository: VodCatalogRepository, series: VodKey, onPlay: ((VodKey) -> Unit)?,
                           heroFocus: FocusRequester, seasonFocus: FocusRequester, onReady: (Boolean) -> Unit) {
    var revision by remember(repository, series) { mutableIntStateOf(0) }
    val load = loadVod(repository, series, revision) { repository.seasons(series) }
    val ready = load is VodLoad.Ready && load.data.isNotEmpty()
    SideEffect { onReady(ready) }
    DisposableEffect(Unit) { onDispose { onReady(false) } }
    when (load) {
        VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
        VodLoad.Failed -> RetryVod { revision++ }
        is VodLoad.Ready -> {
            val seasons = load.data.distinctBy { it.number }.sortedBy { it.number }
            if (seasons.isEmpty()) { Text(stringResource(R.string.ui_vod_empty), color = C.Secondary); return }
            var number by rememberSaveable(series.sourceId, series.mediaId) { mutableIntStateOf(seasons.first().number) }
            val active = number.takeIf { saved -> seasons.any { it.number == saved } } ?: seasons.first().number
            var lastSeasonFocus by remember(series) { mutableIntStateOf(active) }
            val seasonTarget = lastSeasonFocus.takeIf { saved -> seasons.any { it.number == saved } } ?: active
            val episodeFocus = remember(active) { FocusRequester() }
            var episodesReady by remember(active) { mutableStateOf(false) }
            val seasonList = rememberLazyListState()
            LaunchedEffect(seasons) { seasonList.scrollToItem(seasons.indexOfFirst { it.number == active }.coerceAtLeast(0)) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(state = seasonList, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 3.dp)) {
                    items(seasons, key = { it.number }) { season ->
                        TvButton(season.title ?: stringResource(R.string.ui_season, season.number),
                            { number = season.number },
                            Modifier.then(if (season.number == seasonTarget) Modifier.focusRequester(seasonFocus) else Modifier)
                                .onFocusChanged { if (it.isFocused) lastSeasonFocus = season.number }
                                .focusProperties {
                                    up = FocusRequester.Default
                                    down = if (episodesReady) episodeFocus else FocusRequester.Default
                                }, selected = active == season.number)
                    }
                }
                key(active) { EpisodePage(repository, series, active, onPlay, seasonFocus, episodeFocus) { episodesReady = it } }
            }
        }
    }
}

@Composable
private fun EpisodePage(repository: VodCatalogRepository, series: VodKey, season: Int, onPlay: ((VodKey) -> Unit)?,
                        seasonFocus: FocusRequester, episodeFocus: FocusRequester, onReady: (Boolean) -> Unit) {
    var feed by remember(repository, series, season) { mutableStateOf(VodFeed()) }
    var loading by remember(repository, series, season) { mutableStateOf(false) }
    var failed by remember(repository, series, season) { mutableStateOf(false) }
    var revision by remember(repository, series, season) { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(repository, series, season, revision) {
        if (!feed.hasMore) return@LaunchedEffect
        loading = true
        failed = false
        try {
            val cursor = feed.next
            val page = withContext(Dispatchers.IO) {
                VodPagePolicy.episodes(series, season, repository.episodes(series, season, cursor))
            }
            feed = feed.append(cursor, page)
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    SideEffect { onReady(feed.items.isNotEmpty()) }
    DisposableEffect(Unit) { onDispose { onReady(false) } }
    if (feed.items.isEmpty()) {
        when {
            failed -> RetryVod { revision++ }
            loading || !feed.started -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            else -> Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
        }
    } else {
            var selectedEpisode by remember(series, season) { mutableStateOf<VodKey?>(null) }
            var focusedEpisode by remember(series, season) { mutableStateOf<VodKey?>(null) }
            val target = focusedEpisode ?: feed.items.first().key
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
                items(feed.items, key = { it.key.mediaId }) { episode ->
                    Button(onClick = { selectedEpisode = episode.key },
                        modifier = Modifier.width(150.dp).returnFocus()
                            .then(if (episode.key == target) Modifier.focusRequester(episodeFocus) else Modifier)
                            .focusProperties { up = seasonFocus }
                            .onFocusChanged { if (it.isFocused) focusedEpisode = episode.key }
                            .lunaFocusFrame(D.PosterShape),
                        shape = ButtonDefaults.shape(shape = D.PosterShape),
                        colors = lunaButtonColors(selected = episode.key == selectedEpisode),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(5.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            RemoteArtwork("vod:${episode.key.sourceId}", listOf(episode.enrichment?.backdrop, episode.providerMetadata.backdrop,
                                episode.enrichment?.poster, episode.providerMetadata.poster), 256,
                                Modifier.fillMaxWidth().aspectRatio(16f / 9f), ContentScale.Crop)
                            Text(episode.title, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        }
                    }
                }
            }
            feed.items.firstOrNull { it.key == selectedEpisode }?.let { episode ->
                Text(episode.title, color = C.Text)
                episode.overview?.let { Text(it, color = C.Secondary, fontSize = 13.sp) }
                TvButton(stringResource(R.string.ui_watch), { onPlay?.invoke(episode.key) },
                    Modifier.focusProperties { up = episodeFocus }, enabled = onPlay != null)
            }
            if (failed) RetryVod { revision++ }
            else if (loading) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 12.sp)
            LaunchedEffect(feed.items.size, feed.hasMore, loading, failed) {
                if (feed.hasMore && !loading && !failed) {
                    snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                        .first { it >= 0 && it >= feed.items.lastIndex - 2 }
                    revision++
                }
            }
    }
}

@Composable
private fun YearFilter(initial: Int?, onApply: (Int?) -> Unit, onCancel: () -> Unit) {
    var draft by remember(initial) { mutableIntStateOf(initial ?: java.util.Calendar.getInstance().get(java.util.Calendar.YEAR).coerceIn(1800, 2200)) }
    BackHandler { onCancel() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_year), color = C.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("−", { draft-- }, enabled = draft > 1800)
            Text(draft.toString(), color = C.Text)
            TvButton("+", { draft++ }, enabled = draft < 2200)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(R.string.ui_apply), { onApply(draft) })
            TvButton(stringResource(R.string.ui_all), { onApply(null) })
        }
    }
}
