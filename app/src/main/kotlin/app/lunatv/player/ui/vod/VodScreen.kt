package app.lunatv.player.ui.vod

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.unit.Dp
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
import app.lunatv.player.ui.components.InlineVodSearch
import app.lunatv.player.ui.components.LocalLeftDrawer
import app.lunatv.player.ui.components.HideCompactNavigation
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
import app.lunatv.player.data.VodCategoryCache
import app.lunatv.player.data.movieBrowseRepository
import app.lunatv.player.data.seriesRepository
import app.lunatv.player.data.messageRes
import app.lunatv.player.data.VOD_ROOT_POSTER_SIDE
import app.lunatv.player.data.failedProviderArtwork
import app.lunatv.player.data.appliedFields
import app.lunatv.player.data.fallbackFields
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackInfo
import app.lunatv.player.playback.PlaybackRequest
import app.lunatv.player.playback.SeriesPlaybackQueue
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.Flow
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
    val portalCatalog = section == Section.VPORTAL
    val sourceFlow = when {
        portalCatalog -> graph.sources.vportalSources
        kind == MediaKind.SERIES -> graph.sources.seriesSources
        else -> graph.sources.movieSources
    }
    val loaded by sourceFlow.collectAsStateWithLifecycle(initialValue = null)
    val allPolicies by graph.settings.vodGroupPolicies.collectAsStateWithLifecycle(initialValue = null)
    var selectedId by rememberSaveable(section) { mutableStateOf<String?>("") }
    val drawer = LocalLeftDrawer.current
    val sources = loaded?.filter { portalCatalog == (it.kind == SourceKind.VPORTAL.name) }
    if (sources == null || allPolicies == null) {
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
        val policies = remember(allPolicies, sources, selectedSource, kind) {
            (selectedSource?.let { listOf(it) } ?: sources).mapNotNull { source ->
                allPolicies?.get(kind to source.id)?.takeUnless { it == PlaylistGroupPolicy() }?.let { source.id to it }
            }.toMap()
        }
        val repository: PlayableVodRepository = remember(sources, activeId, memory, kind, policies) {
            if (selectedSource == null) {
                memory?.all(sources, kind, graph.sources, policies) ?: CombinedVodRepository(sources.map { source ->
                    val base = if (kind == MediaKind.SERIES) seriesRepository(source, graph.sources)
                        else movieBrowseRepository(source, graph.sources)
                    withVodGroups(base, kind, policies[source.id])
                }, vodBrowseRevision(allRevision(sources), policies))
            } else {
                val base = if (kind == MediaKind.SERIES)
                    memory?.series(selectedSource, graph.sources) ?: seriesRepository(selectedSource, graph.sources)
                else memory?.movies(selectedSource, graph.sources) ?: movieBrowseRepository(selectedSource, graph.sources)
                withVodGroups(base, kind, policies[selectedSource.id])
            }
        }
        val scope = rememberCoroutineScope()
        var opening by remember(repository) { mutableStateOf(false) }
        var failed by remember(repository) { mutableStateOf(false) }
        var playbackJob by remember(repository) { mutableStateOf<Job?>(null) }
        DisposableEffect(repository) { onDispose { playbackJob?.cancel() } }
        val browseRevision = remember(selectedSource, sources, policies) {
            vodBrowseRevision(selectedSource?.revision ?: allRevision(sources), policies)
        }
        val allLabel = stringResource(R.string.catalog_all_playlists)
        val playlistLabel = selectedSource?.name ?: allLabel
        val sourceRows = listOf(DrawerCategory(null, allLabel)) + sources.map { DrawerCategory(it.id, it.name) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 13.sp)
            if (opening) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 13.sp)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                VodCatalog(repository, kind, onExit = { drawer?.groups() },
                    browseRevision = browseRevision,
                    preferInitialCategory = if (selectedSource != null)
                        selectedSource.kind == SourceKind.XTREAM.name
                    else sources.any { it.kind == SourceKind.XTREAM.name },
                    categoryUpdates = { force ->
                        graph.vodCategories.observe(
                            selectedSource?.let { listOf(it) } ?: sources, kind, force)
                    },
                    playlistLabel = playlistLabel, sourceRows = sourceRows, selectedSourceId = activeId,
                    onSourceSelect = { id ->
                        if (id != activeId) {
                            playbackJob?.cancel()
                            selectedId = id
                        }
                    }, onPlayItem = { key, listed ->
                        val source = sources.firstOrNull { it.id == key.sourceId }
                        if (!opening && source != null && key.sourceId in repository.sourceIds) {
                            opening = true
                            failed = false
                            val browseSession = memory?.session(repository.sourceId, kind, browseRevision)
                            val playingViewport = browseSession?.let { it.view(it.category, it.query) }
                            playbackJob = scope.launch {
                                try {
                                    val item = VodPagePolicy.details(key, if (listed != null) repository.details(listed) else repository.details(key))
                                    val progress = graph.library.progress(LibraryKey.vod(key))
                                    val prefs = graph.settings.playback.first()
                                    if (key.kind == MediaKind.EPISODE || key.kind == MediaKind.SERIES)
                                        graph.sources.checkSeriesSource(source)
                                    else graph.sources.checkMovieSource(source)
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    val resume = progress?.resumeMs ?: 0L
                                    val launch = if (key.kind == MediaKind.EPISODE) {
                                        SeriesPlaybackQueue(repository, source.name) { episode ->
                                            val parent = episode.parentSeriesId
                                            val season = episode.season
                                            if (parent != null && season != null) {
                                                val series = VodKey(episode.key.sourceId, MediaKind.SERIES, parent)
                                                if (playingViewport != null && ((playingViewport.actionsKey == series &&
                                                    playingViewport.episodesOpen) || browseSession?.selected == series)) {
                                                    playingViewport.episodePosition = VodEpisodePosition(series, season, episode.key)
                                                }
                                            }
                                        }.launch(item, prefs, resume)
                                    } else PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, resume) {
                                        repository.resolve(item)
                                    }, prefs, PlaybackInfo(item.title, source.name), LibraryItem.vod(item))
                                    if (key.kind == MediaKind.MOVIE) {
                                        playingViewport?.closeActions()
                                        browseSession?.selected = null
                                    }
                                    onPlayback(launch)
                                } catch (e: CancellationException) { throw e }
                                  catch (_: Exception) { failed = true }
                                finally { opening = false }
                            }
                        }
                    })
            }
        }
    } else if (debug && demo && !portalCatalog) {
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
            if (debug && !portalCatalog) item { TvButton(stringResource(R.string.ui_demo_open), { demo = true }) }
        }
    }
}

/** Source-independent browser. The repository, not Compose, owns catalog content. */
@Composable
internal fun VodCatalog(repository: VodCatalogRepository, kind: MediaKind, onExit: () -> Unit,
                        onPlay: ((VodKey) -> Unit)? = null, browseRevision: String = "",
                        playlistLabel: String = "", sourceRows: List<DrawerCategory> = emptyList(),
                        selectedSourceId: String? = null, onSourceSelect: ((String?) -> Unit)? = null,
                        categoryUpdates: ((Boolean) -> Flow<VodCategoryCache.State>)? = null,
                        preferInitialCategory: Boolean = false,
                        onPlayItem: ((VodKey, VodItem?) -> Unit)? = null) {
    val drawer = LocalLeftDrawer.current
    val categoriesOpen = drawer?.level != null
    fun openCategories() { drawer?.groups() }
    val memory = LocalVodBrowseMemory.current
    val session = remember(memory, repository.sourceId, kind, browseRevision) { memory?.session(repository.sourceId, kind, browseRevision) ?: VodBrowseSession() }
    var category by session::category
    var query by session::query
    var searchDraft by remember(session) { mutableStateOf(query.text) }
    var searchFocused by remember(session) { mutableStateOf(false) }
    var yearPicker by remember(repository, kind) { mutableStateOf(false) }
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = AppearancePreferences())
    val columns = VOD_POSTER_COLUMNS
    val viewport = remember(session, category, query, session.groupRouteVersion) { session.view(category, query) }
    var feed by viewport::feed
    var fetching by remember(repository, kind, category, query) { mutableStateOf(false) }
    var failed by remember(repository, kind, category, query) { mutableStateOf(false) }
    var request by remember(repository, kind, category, query) { mutableIntStateOf(0) }
    var restartRequired by remember(repository, kind, category, query) { mutableStateOf(false) }
    val playAction: ((VodKey) -> Unit)? = onPlayItem?.let { play ->
        { key -> play(key, feed.items.firstOrNull { it.key == key }) }
    } ?: onPlay
    val grid = viewport.grid
    var focused by viewport::focused
    var actionsKey by viewport::actionsKey
    var episodesOpen by viewport::episodesOpen
    LaunchedEffect(categoriesOpen) { if (categoriesOpen) viewport.closeActions() }
    DisposableEffect(session) { onDispose { session.trim() } }
    var revision by remember(repository, kind) { mutableIntStateOf(0) }
    var selected by session::selected
    var restore by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    var contextTarget by remember(repository, kind, category, query) { mutableStateOf<ContextTarget<VodItem>?>(null) }
    val cardScope = rememberCoroutineScope()
    var cardJob by remember(repository, viewport) { mutableStateOf<Job?>(null) }
    var cardOpening by remember(repository, viewport) { mutableStateOf<VodKey?>(null) }
    var cardFailed by remember(repository, viewport) { mutableStateOf(false) }
    DisposableEffect(repository, viewport) { onDispose { cardJob?.cancel() } }
    fun openCard(key: VodKey, information: Boolean = false) {
        val row = feed.items.firstOrNull { it.key == key } ?: return
        if (cardOpening == key) return
        cardJob?.cancel()
        cardFailed = false
        fun show(item: VodItem) {
            focused = item.key
            viewport.closeActions()
            if (information) { selected = item.key; restore = item.key }
            else actionsKey = item.key
        }
        if (!row.needsKindResolution) { cardOpening = null; show(row); return }
        cardOpening = key
        cardJob = cardScope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) { repository.openCatalogItem(row) }
                ensureActive()
                require(resolved.key.sourceId == row.key.sourceId && !resolved.needsKindResolution)
                if (feed.items.none { it.key == row.key }) return@launch
                feed = feed.copy(items = feed.items.map { if (it.key == row.key) resolved else it }.distinctBy { it.key })
                show(resolved)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { cardFailed = true }
            finally { if (cardOpening == key) cardOpening = null }
        }
    }
    // Real providers first emit the stored snapshot, then refreshed rows. Neither
    // refresh nor retry replaces the repository, viewport, query or grid state.
    var cachedCategoryState by remember(repository, kind) {
        mutableStateOf<VodLoad<List<VodCategory>>>(VodLoad.Loading)
    }
    var cachedCategoryFailed by remember(repository, kind) { mutableStateOf(false) }
    var cachedSummaries by remember(repository, kind) { mutableStateOf<Map<String, VodCategorySummary>>(emptyMap()) }
    val restrictedGroups = when (repository) {
        is VisibleVodRepository -> repository.restricted
        is CombinedVodRepository -> repository.restrictedGroups
        else -> false
    }
    if (categoryUpdates != null) {
        val updates by rememberUpdatedState(categoryUpdates)
        LaunchedEffect(repository, kind, revision) {
            cachedCategoryFailed = false
            try {
                updates(revision > 0).collect { result ->
                    if (result.summaries.isNotEmpty()) {
                        val (rows, groupSignature) = withContext(Dispatchers.IO) {
                            val rows = when (repository) {
                                is CombinedVodRepository -> repository.replaceCategories(kind, result.summaries.mapValues { it.value.categories })
                                is VisibleVodRepository -> repository.replaceCategories(result.summaries[repository.sourceId]?.categories.orEmpty())
                                else -> result.summaries[repository.sourceId]?.categories.orEmpty()
                            }
                            val signature = if (restrictedGroups) PlaylistIdentity.digest("vod.visible.summaries",
                                *result.summaries.toSortedMap().flatMap { (source, summary) ->
                                    listOf(source) + summary.categories.flatMap { listOf(it.id, it.title, it.parentId.orEmpty()) }
                                }.toTypedArray()) else null
                            rows to signature
                        }
                        groupSignature?.let(session::updateGroupRoutes)
                        cachedSummaries = result.summaries
                        cachedCategoryState = VodLoad.Ready(rows)
                    } else if (cachedCategoryState !is VodLoad.Ready) {
                        cachedCategoryState = if (result.loading) VodLoad.Loading else VodLoad.Failed
                    }
                    cachedCategoryFailed = result.failed
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (cachedCategoryState !is VodLoad.Ready) cachedCategoryState = VodLoad.Failed
                cachedCategoryFailed = true
            }
        }
    }
    val categoryLoad = if (categoryUpdates == null)
        loadVod(repository, kind, revision) { repository.categories(kind) } else cachedCategoryState
    LaunchedEffect(session, categoryLoad, restrictedGroups) {
        if (restrictedGroups && categoryLoad is VodLoad.Ready && category != null &&
            categoryLoad.data.none { it.id == category }) {
            category = null
            restore = null
            selected = null
        }
    }
    LaunchedEffect(session, preferInitialCategory, categoryLoad) {
        if (!session.categoryInitialized) {
            if (!preferInitialCategory) session.categoryInitialized = true
            else if (categoryLoad is VodLoad.Ready && categoryLoad.data.isNotEmpty()) {
                category = categoryLoad.data.first().id
                session.categoryInitialized = true
            }
        }
    }
    fun applySearch() {
        val text = searchDraft.trim()
        if (query.text != text) {
            if (text.isNotBlank() && repository.searchRequiresAll) category = null
            query = query.copy(text = text); restore = null
        }
    }
    LaunchedEffect(session, searchDraft) {
        delay(350)
        applySearch()
    }
    // A restricted repository must have the visible category routes installed
    // before issuing All or a selected-category query.
    val groupRoutesReady = !restrictedGroups || categoryLoad is VodLoad.Ready
    val availableOrders = if (restrictedGroups && category == null) setOf(VodOrder.SOURCE) else repository.supportedOrders
    LaunchedEffect(availableOrders, query.order) {
        if (query.order !in availableOrders) query = query.copy(order = VodOrder.SOURCE)
    }
    LaunchedEffect(repository, kind, category, query, request, session.categoryInitialized, groupRoutesReady, session.groupRouteVersion) {
        if (query.order !in availableOrders || !groupRoutesReady ||
            (preferInitialCategory && !session.categoryInitialized)) return@LaunchedEffect
        if (!feed.hasMore || (feed.started && request == 0)) return@LaunchedEffect
        fetching = true
        failed = false
        restartRequired = false
        try {
            val cursor = feed.next
            val page = withContext(Dispatchers.IO) {
                VodPagePolicy.catalog(repository.sourceIds, kind, repository.queryPage(kind, category, query, cursor),
                    repository.mixedCatalog)
            }
            feed = feed.append(cursor, page, allowDuplicateContinuation =
                repository.allowDuplicateCatalogPages || restrictedGroups && category == null)
        } catch (e: CancellationException) { throw e }
          catch (e: ProviderException) {
              failed = true
              restartRequired = e.reason == ProviderFailure.INCOMPLETE && feed.next != null
          }
          catch (_: Exception) { failed = true }
        finally { fetching = false }
    }

    fun retryPage() {
        // A refreshed provider order invalidates old offsets. Keep the existing
        // grid until the user explicitly retries, then restart from a clean feed.
        if (restartRequired) {
            restore = focused
            feed = VodFeed()
        }
        request++
    }

    fun back() {
        if (cardOpening != null) { cardJob?.cancel(); cardOpening = null; return }
        if (episodesOpen || actionsKey != null) { viewport.closeActions() }
        else if (selected != null) { restore = selected; selected = null }
        else if (yearPicker) yearPicker = false
        else if (searchFocused && searchDraft != query.text) { searchDraft = query.text; searchFocused = false }
        else onExit()
    }
    BackHandler(enabled = drawer?.level == null) { back() }
    val key = selected
    HideCompactNavigation(key != null || yearPicker || actionsKey != null || episodesOpen || contextTarget != null)
    val categoryRows = when (categoryLoad) {
        is VodLoad.Ready -> categoryLoad.data.distinctBy { it.id }
        else -> emptyList()
    }
    val summaryText = if (categoryUpdates != null && categoryLoad is VodLoad.Ready) {
        val parts = mutableListOf(stringResource(R.string.vod_summary_categories, categoryRows.size))
        // Raw endpoint counts may include legacy series; never label them "movies".
        // For All Playlists, do not add overlapping/unknown provider totals.
        val counts = cachedSummaries[repository.sourceId]?.endpointCounts.orEmpty()
        if ("vod" in counts) parts.add(stringResource(R.string.vod_summary_vod_rows, counts["vod"]?.toString() ?: "—"))
        if ("series" in counts) parts.add(stringResource(R.string.vod_summary_series_rows, counts["series"]?.toString() ?: "—"))
        if ("vportal_memberships" in counts) parts.add(stringResource(R.string.vportal_memberships,
            counts["vportal_memberships"]?.toString() ?: "—"))
        parts.joinToString(" · ")
    } else null
    RegisterDrawerCategories(if (key == null && !yearPicker) DrawerCategories(
        stringResource(R.string.ui_categories),
        listOf(DrawerCategory(null, stringResource(R.string.ui_all))) + categoryRows.map { DrawerCategory(it.id, it.title) },
        category, { id ->
            session.categoryInitialized = true
            if (category != id) {
                if (id != null && repository.searchRequiresAll && query.text.isNotBlank()) {
                    searchDraft = ""; query = query.copy(text = "")
                }
                category = id; restore = null
            }
        },
        loading = categoryLoad == VodLoad.Loading, failed = categoryLoad == VodLoad.Failed || cachedCategoryFailed,
        retry = { revision++ },
        sources = sourceRows, selectedSource = selectedSourceId, onSourceSelect = onSourceSelect,
        summary = summaryText)
        else null)
    if (key != null) {
        VodDetails(repository, key, playAction,
            position = viewport.episodePosition, onPosition = { viewport.episodePosition = it },
            listedItem = feed.items.firstOrNull { it.key == key })
        return
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {

        if (yearPicker) {
            YearFilter(query.year, onApply = { query = query.copy(year = it); restore = null; yearPicker = false },
                onCancel = { yearPicker = false })
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) {
                    TvButton(playlistLabel.ifBlank { stringResource(R.string.ui_categories) },
                        { openCategories() }, Modifier.openMenuOnLeft { openCategories() }.testTag("vod_playlist_name"))
                }
                if (repository.supportsSearch) InlineVodSearch(searchDraft, { searchDraft = it },
                    onSubmit = { applySearch() }, onFocus = { searchFocused = it },
                    modifier = Modifier.width(220.dp))
            }
        }
        if (cardOpening != null) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 12.sp)
        if (cardFailed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 12.sp)
        if (!yearPicker) Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!groupRoutesReady) {
                if (categoryLoad == VodLoad.Failed) RetryVod { revision++ }
                else Text(stringResource(R.string.ui_loading), color = C.Secondary)
            } else if (feed.items.isEmpty()) {
                when {
                    failed -> RetryVod(retry = ::retryPage)
                    (!groupRoutesReady || (preferInitialCategory && !session.categoryInitialized)) && categoryLoad == VodLoad.Failed ->
                        RetryVod { revision++ }
                    preferInitialCategory && !session.categoryInitialized && categoryLoad is VodLoad.Ready &&
                        categoryLoad.data.isEmpty() -> Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                    fetching || !feed.started -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
                    else -> Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                }
            } else Column(Modifier.fillMaxSize()) {
                VodGrid(repository, feed.items, actionsKey ?: focused ?: restore, grid, appearance, Modifier.weight(1f),
                    onFocus = {
                        if (cardOpening != null && cardOpening != it) cardJob?.cancel()
                        focused = it
                    }, onSelect = { openCard(it) },
                    expanded = actionsKey != null, episodesOpen = episodesOpen,
                    episodePosition = viewport.episodePosition, onEpisodePosition = { viewport.episodePosition = it },
                    hasMore = feed.hasMore && !failed,
                    onWatch = playAction?.let { play -> { key ->
                        if (key.kind == MediaKind.SERIES) episodesOpen = true
                        else play(key)
                    } }, onEpisodePlay = playAction,
                    onCategories = { openCategories() }, onContext = { contextTarget = it },
                    allowTmdbArtwork = repository.supportsTmdb && !categoriesOpen && contextTarget == null,
                    restoreFocusAllowed = !categoriesOpen && contextTarget == null,
                    searchFocused = searchFocused)
                if (failed) RetryVod(retry = ::retryPage)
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
            openCard(item.key, information = true)
        }, false))
        if (item.key.kind == MediaKind.MOVIE && !item.needsKindResolution && playAction != null)
            add(ContextAction(stringResource(R.string.ui_watch), { playAction.invoke(item.key) }, false))
        if (availableOrders.size > 1) {
            val orders = VodOrder.entries.filter { it in availableOrders }
            val nextOrder = orders[(orders.indexOf(query.order) + 1) % orders.size]
            val label = when (nextOrder) {
                VodOrder.SOURCE -> R.string.ui_order_source
                VodOrder.TITLE_ASC -> R.string.ui_order_asc
                VodOrder.TITLE_DESC -> R.string.ui_order_desc
                VodOrder.YEAR_DESC -> R.string.ui_order_year
                VodOrder.RATING_DESC -> R.string.ui_order_rating
            }
            add(ContextAction("⇅ " + stringResource(label), {
                query = query.copy(order = nextOrder); restore = null
            }, false))
        }
        if (repository.supportsYearFilter) add(ContextAction(stringResource(R.string.ui_year), {
            searchFocused = false; yearPicker = true
        }, false))
        if (query != VodQuery() || searchDraft.isNotBlank()) add(ContextAction(stringResource(R.string.ui_clear), {
            searchDraft = ""; query = VodQuery(); restore = null
        }, false))
        item.year?.takeIf { repository.supportsYearFilter && query.year != it }?.let { year ->
            add(ContextAction(stringResource(R.string.ui_context_year, year), {
                query = query.copy(year = year); restore = null
            }, false))
        }
    }, onClosed = { contextTarget = null })
}

@Composable
private fun RetryVod(modifier: Modifier = Modifier, retry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_load_failed), color = C.Secondary)
        TvButton(stringResource(R.string.catalog_reload), retry, modifier)
    }
}

private data class PreparedVodCard(val catalog: VodItem, val item: VodItem,
                                   val detailsChecked: Boolean, val metadataChecked: Boolean) {
    fun matches(row: VodItem): Boolean = catalog == row
}

private data class FocusedVodInfo(val catalog: VodItem, val at: Long, val item: VodItem) {
    fun fresh(row: VodItem, now: Long) = catalog == row && now - at in 0L until 600_000L
}

@Composable
private fun VodGrid(repository: VodCatalogRepository, rows: List<VodItem>, restore: VodKey?,
                    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
                    appearance: AppearancePreferences, modifier: Modifier, onFocus: (VodKey) -> Unit,
                    onSelect: (VodKey) -> Unit, onCategories: () -> Unit, onContext: (ContextTarget<VodItem>) -> Unit,
                    allowTmdbArtwork: Boolean, restoreFocusAllowed: Boolean, searchFocused: Boolean,
                    expanded: Boolean, episodesOpen: Boolean, episodePosition: VodEpisodePosition?,
                    onEpisodePosition: (VodEpisodePosition) -> Unit, hasMore: Boolean,
                    onWatch: ((VodKey) -> Unit)?, onEpisodePlay: ((VodKey) -> Unit)?) {
    val editingSearch by rememberUpdatedState(searchFocused)
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.tmdb.preferences.collectAsStateWithLifecycle(initialValue = null)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].toLanguageTag()
    val active = prefs?.takeIf { it.active }
    val policies by graph.tmdb.sourcePolicies.collectAsStateWithLifecycle(initialValue = null)
    // A policy change on an unrelated playlist must not discard this grid's work.
    val policyMap = remember(policies, repository.sourceIds) {
        policies?.let { values -> repository.sourceIds.associateWith { values[it] ?: TmdbEnrichmentPolicy() } }
    }
    val prepared = remember(grid, active, policyMap, locale, appearance.showRating) { mutableStateMapOf<VodKey, PreparedVodCard>() }
    val artworkConfig = remember(grid, active, policyMap, locale) { Any() }
    val configReady = !repository.supportsTmdb || (prefs != null && policyMap != null)
    fun policy(key: VodKey): TmdbEnrichmentPolicy = policyMap?.get(key.sourceId) ?: TmdbEnrichmentPolicy()
    fun earlyPoster(row: VodItem): Boolean = canShowProviderPoster(configReady,
        active != null && repository.supportsTmdb(row.key), policy(row.key), row.providerMetadata.poster)
    val focus = remember { FocusRequester() }
    val targetItem = remember(rows, restore) { rows.firstOrNull { it.key == restore } ?: rows.first() }
    val target = targetItem.key
    val targetIndex = rows.indexOfFirst { it.key == target }.coerceAtLeast(0)
    var pendingIndex by remember(grid) { mutableStateOf<Int?>(null) }
    val directionPress = remember(grid) { VodDirectionPress() }
    val pendingTarget = pendingIndex?.let { rows.getOrNull(it)?.key }
    val focusTarget = pendingTarget ?: target
    val slide by animateFloatAsState(if (expanded) 1f else 0f, tween(280), label = "vod_actions_slide")
    val actionFocus = remember { FocusRequester() }
    val seasonFocus = remember(target) { FocusRequester() }
    val showEpisodes = expanded && episodesOpen && target.kind == MediaKind.SERIES
    var partInfo by remember(target, showEpisodes, artworkConfig) { mutableStateOf<VodPartInfo?>(null) }
    var seasonsReady by remember(target, showEpisodes) { mutableStateOf(false) }
    var seasonRevision by remember(repository, target) { mutableIntStateOf(0) }

    // Eligible provider artwork renders independently of optional metadata.
    // A row change cancels obsolete work; horizontal focus movement does not.
    val latestIndex by rememberUpdatedState(targetIndex)
    val preparedAt = remember(grid, active, policyMap, locale, appearance.showRating) { mutableMapOf<VodKey, Long>() }
    val requestedRow = vodRowStart(targetIndex)
    LaunchedEffect(grid, rows, artworkConfig, configReady, restoreFocusAllowed, searchFocused, expanded, requestedRow, appearance.showRating) {
        if (!configReady || !restoreFocusAllowed || searchFocused) return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        val window = vodPreparationIndices(rows.size, targetIndex).map { rows[it].key }.toSet()
        val currentRowKeys = vodInitialRowIndices(rows.size, targetIndex).map { rows[it].key }.toSet()
        preparedAt.keys.filter { it !in currentRowKeys && now - (preparedAt[it] ?: 0L) >= 600_000L }.forEach {
            preparedAt.remove(it); prepared.remove(it)
        }
        val completed = hashSetOf<VodKey>()
        while (true) {
            val current = latestIndex
            val order = if (expanded) listOf(current) else
                vodMetadataOrder(rows.size, current) { !earlyPoster(rows[it]) }
            val index = order.firstOrNull { i ->
                val row = rows[i]
                row.key !in completed && prepared[row.key]?.matches(row) != true
            } ?: break
            val row = rows[index]
            completed.add(row.key)
            val rule = policy(row.key)
            val mayEnrich = !row.needsKindResolution && active != null && repository.supportsTmdb(row.key) && policyMap != null && rule.enabled
            // The grid needs title, poster and optionally rating. Full preview
            // details are deferred unless the card itself needs provider data or
            // strict TMDB matching; keep large series-info requests near focus.
            val near = index == current || kotlin.math.abs(index - current) == 1 ||
                index == vodVerticalTarget(current, rows.size, true, false) ||
                index == vodVerticalTarget(current, rows.size, false, false)
            val initialUnavailable = if (mayEnrich)
                graph.artwork.failedProviderArtwork(row, rule, probeBackdrop = false, backgroundVod = true)
            else emptySet()
            val needDetail = needsVodGridDetails(row, rule.takeIf { mayEnrich }, appearance.showRating, initialUnavailable)
            val detail = if (needDetail && (row.key.kind == MediaKind.MOVIE || near)) {
                withTimeoutOrNull(1800L) {
                    try {
                        withContext(Dispatchers.IO) { VodPagePolicy.details(row.key, repository.details(row)) }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
            } else null
            val merged = row.withPreviewDetails(detail).copy(enrichment = null)
            val unavailable = if (mayEnrich && (merged.providerMetadata.poster != row.providerMetadata.poster ||
                    merged.providerMetadata.backdrop != row.providerMetadata.backdrop))
                graph.artwork.failedProviderArtwork(merged, rule, probeBackdrop = false, backgroundVod = true)
            else initialUnavailable
            val lookup = if (mayEnrich && active != null &&
                rule.needsLookup(merged, vodGridFields(appearance.showRating), unavailable))
                withTimeoutOrNull(1800L) { graph.tmdb.lookup(merged, active, locale, rule) }
            else null
            val item = merged.copy(enrichment = if (mayEnrich)
                rule.select(merged, lookup?.metadata, unavailable) else null)
            val fullNeedsDetail = needDetail || needsVodPreviewDetails(row) ||
                (mayEnrich && rule.needsLookup(row, unavailable = initialUnavailable))
            val fullNeedsLookup = mayEnrich && rule.needsLookup(merged, unavailable = unavailable)
            ensureActive()
            prepared[row.key] = PreparedVodCard(row, item,
                detailsChecked = !fullNeedsDetail || detail != null,
                metadataChecked = !fullNeedsLookup || lookup != null)
            graph.tmdb.diagnostics.applied(row.key.sourceId, item.enrichment.appliedFields(),
                item.enrichment.fallbackFields(unavailable))
            preparedAt[row.key] = android.os.SystemClock.elapsedRealtime()
            while (prepared.size > 128) {
                val oldest = preparedAt.entries.filter { it.key !in window }.minByOrNull { it.value }?.key
                    ?: preparedAt.minByOrNull { it.value }?.key ?: break
                preparedAt.remove(oldest); prepared.remove(oldest)
            }
        }
    }

    // Titles and eligible provider posters do not wait for prepared metadata.
    val card = prepared[target]?.takeIf { it.matches(targetItem) }
    // Fetch omitted details only after stable focus, for movies and series.
    // Reuse a completed grid detail response; never re-request it just because
    // TMDB text was deferred. A changed catalogue row invalidates the result.
    val extraInfo = remember(grid, artworkConfig, appearance.showRating) { mutableStateMapOf<VodKey, FocusedVodInfo>() }
    LaunchedEffect(target, card?.catalog, card?.detailsChecked, card?.metadataChecked,
        artworkConfig, appearance.showRating, restoreFocusAllowed, searchFocused) {
        val current = card ?: return@LaunchedEffect
        if ((current.detailsChecked && current.metadataChecked) ||
            !restoreFocusAllowed || searchFocused) return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (extraInfo[target]?.fresh(targetItem, now) == true) return@LaunchedEffect
        delay(300)
        val detail = if (!current.detailsChecked) withTimeoutOrNull(1800L) {
            try {
                withContext(Dispatchers.IO) { VodPagePolicy.details(target, repository.details(targetItem)) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        } else null
        val merged = current.item.withPreviewDetails(detail).copy(enrichment = null)
        val rule = policy(target)
        val mayEnrich = !targetItem.needsKindResolution && active != null && allowTmdbArtwork && repository.supportsTmdb(target) &&
            policyMap != null && rule.enabled
        // The grid/selected artwork repair owns the image probes; metadata
        // enrichment only observes completed failures, not another HTTP load.
        val unavailable = if (mayEnrich)
            graph.artwork.failedProviderArtwork(merged, rule, probePoster = false, probeBackdrop = false)
        else emptySet()
        val result = if (mayEnrich && active != null &&
            (!current.metadataChecked || detail != null) && rule.needsLookup(merged, unavailable = unavailable))
            withTimeoutOrNull(1800L) { graph.tmdb.lookup(merged, active, locale, rule) }
        else null
        ensureActive()
        val enrichment = if (mayEnrich) {
            if (result != null) rule.select(merged, result.metadata, unavailable)
            else if (detail == null) current.item.enrichment else null
        } else null
        // A timeout is not a successful detail result: do not memoize it as
        // complete for ten minutes. A subsequent focus may retry.
        if (!current.detailsChecked && detail == null) return@LaunchedEffect
        if (mayEnrich && !current.metadataChecked && rule.needsLookup(merged, unavailable = unavailable) &&
            result == null) return@LaunchedEffect
        extraInfo[target] = FocusedVodInfo(targetItem, android.os.SystemClock.elapsedRealtime(),
            merged.copy(enrichment = enrichment))
        if (result != null)
            graph.tmdb.diagnostics.applied(target.sourceId, enrichment.appliedFields(), enrichment.fallbackFields(unavailable))
        while (extraInfo.size > 16) {
            val oldest = extraInfo.minByOrNull { it.value.at }?.key ?: break
            extraInfo.remove(oldest)
        }
    }
    val selected = extraInfo[target]?.takeIf {
        it.fresh(targetItem, android.os.SystemClock.elapsedRealtime())
    }?.item?.let { detail ->
        // Late text/backdrop enrichment must not replace the grid's published
        // poster choice. Selected repair may already have resolved a backdrop.
        val images = card?.item?.enrichment
        val enriched = detail.enrichment
        detail.copy(enrichment = enriched?.copy(
            poster = images?.poster, backdrop = images?.backdrop ?: enriched.backdrop)
            ?: images)
    } ?: card?.item ?: targetItem.copy(enrichment = null)
    val listed = selected.copy(enrichment = null)
    val discoverSeasons = target.kind == MediaKind.SERIES && restoreFocusAllowed && !searchFocused
    val deferredProvider = repository.deferSeasonDiscovery(target)
    val seasonLoad = loadVod(repository, target, seasonRevision, discoverSeasons, targetItem.providerRoute) {
        if (!discoverSeasons) emptyList()
        else {
            // VPortal may need to traverse the selected series. A longer stable
            // focus debounce cancels work during fast grid navigation. Opening
            // actions reuses the same load instead of starting it again.
            delay(if (deferredProvider) 800L else 300L)
            repository.seasons(targetItem).distinctBy { it.number }.sortedBy { it.number }
        }
    }
    val seasonCount = (seasonLoad as? VodLoad.Ready)?.data
        ?.takeIf { discoverSeasons && it.none(VodSeason::partialList) }?.size

    // Repair a selected card only after confirmed provider image failures.
    // Do not probe a backdrop ahead of the visible posters in the grid pass.
    LaunchedEffect(target, card, active, policyMap, locale, restoreFocusAllowed, searchFocused, expanded) {
        val current = card ?: return@LaunchedEffect
        val expected = active ?: return@LaunchedEffect
        if (targetItem.needsKindResolution || !allowTmdbArtwork || !repository.supportsTmdb(target) || policyMap == null || !restoreFocusAllowed || searchFocused || expanded) return@LaunchedEffect
        val rule = policy(target)
        if (!rule.enabled) return@LaunchedEffect
        delay(300)
        val provider = current.item.copy(enrichment = null)
        val unavailable = graph.artwork.failedProviderArtwork(provider, rule, backgroundVod = true)
            .filterTo(mutableSetOf()) { field ->
                when (field) {
                    TmdbField.POSTER -> current.item.enrichment?.poster == null
                    TmdbField.BACKDROP -> current.item.enrichment?.backdrop == null
                    else -> false
                }
            }
        if (unavailable.isEmpty()) return@LaunchedEffect
        val raw = withTimeoutOrNull(1800L) { graph.tmdb.lookup(provider, expected, locale, rule) }?.metadata
        val replacement = rule.select(provider, raw, unavailable)
        val posterCandidate = replacement?.poster?.takeIf { TmdbField.POSTER in unavailable }
        val backdropCandidate = replacement?.backdrop?.takeIf { TmdbField.BACKDROP in unavailable }
        val poster = posterCandidate?.takeIf { url ->
            withTimeoutOrNull(1200L) { graph.artwork.load("vod:${target.sourceId}", listOf(url), VOD_ROOT_POSTER_SIDE, backgroundVod = true) } != null
        }
        val backdrop = backdropCandidate?.takeIf { url ->
            withTimeoutOrNull(1200L) { graph.artwork.load("vod:${target.sourceId}", listOf(url), 1024, backgroundVod = true) } != null
        }
        if (poster == null && backdrop == null) return@LaunchedEffect
        ensureActive()
        if (prepared[target] == current) {
            val old = current.item.enrichment ?: VodMetadata()
            val next = old.copy(poster = poster ?: old.poster, backdrop = backdrop ?: old.backdrop)
            prepared[target] = current.copy(item = current.item.copy(enrichment = next))
            val count = listOfNotNull(poster, backdrop).size
            graph.tmdb.diagnostics.applied(target.sourceId, count, count)
        }
    }
    // Wait for the visible row to have a cache hit or a completed failure
    // before speculative requests. No polling, no bitmap copies in the plan.
    fun posterRequest(index: Int): Pair<VodKey, List<String>>? {
        val row = rows[index]
        val ready = prepared[row.key]?.takeIf { it.matches(row) }
        if (ready == null && !earlyPoster(row)) return null
        val item = ready?.item ?: row.copy(enrichment = null)
        return row.key to listOf(item.enrichment?.poster, item.providerMetadata.poster)
            .mapNotNull(ArtworkPolicy::url).distinct()
    }
    val visiblePosters = vodInitialRowIndices(rows.size, targetIndex).map(::posterRequest)
    val adjacentPosters = vodAdjacentPosterIndices(rows.size, targetIndex).mapNotNull(::posterRequest)
    LaunchedEffect(artworkConfig, requestedRow, visiblePosters, adjacentPosters,
        restoreFocusAllowed, searchFocused, expanded) {
        if (!restoreFocusAllowed || searchFocused || expanded || visiblePosters.any { it == null } ||
            adjacentPosters.isEmpty()) return@LaunchedEffect
        delay(600)
        val ready = withTimeoutOrNull(12_000L) {
            graph.artwork.vodRevision.first {
                visiblePosters.filterNotNull().all { (key, urls) ->
                    val scope = "vod:${key.sourceId}"
                    graph.artwork.cachedCandidate(scope, urls, VOD_ROOT_POSTER_SIDE) != null ||
                        urls.all { graph.artwork.knownUnavailable(scope, it, VOD_ROOT_POSTER_SIDE) }
                }
            }
        }
        if (ready == null) return@LaunchedEffect
        for ((key, urls) in adjacentPosters) {
            graph.artwork.load("vod:${key.sourceId}", urls, VOD_ROOT_POSTER_SIDE,
                backgroundVod = true, prefetch = true)
        }
    }
    val backdropItem = selected
    val backdropUrls = listOf(backdropItem.enrichment?.backdrop, backdropItem.providerMetadata.backdrop)
        .mapNotNull(ArtworkPolicy::url).distinct().ifEmpty {
            listOf(selected.enrichment?.backdrop, selected.providerMetadata.backdrop).mapNotNull(ArtworkPolicy::url).distinct()
        }
    var backdropRequest by remember(grid, artworkConfig) { mutableStateOf<Pair<VodKey, List<String>>?>(null) }
    LaunchedEffect(target, backdropUrls, card, artworkConfig) {
        if (card == null) return@LaunchedEffect
        // Prepared neighbors normally hit RAM; don't add a second debounce.
        backdropRequest = target to backdropUrls
    }
    val focusedRow = vodRowStart(rows.indexOfFirst { it.key == target })
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val posterRowHeight = vodPosterRowHeight(maxWidth.value, maxHeight.value, D.CardGap.value).dp
        val peek = vodNextRowPeekHeight(maxHeight.value, posterRowHeight.value, D.CardGap.value).dp
        val previewSpace = if (peek > 0.dp) D.CardGap + peek else 0.dp
        val infoHeight = maxHeight - posterRowHeight - previewSpace
        backdropRequest?.let { (key, urls) ->
            // The common backdrop slot deliberately retains the previous frame until the
            // next selected image decodes; a failed replacement clears it.
            RemoteArtwork("vod:${key.sourceId}", urls, 1024, Modifier.matchParentSize(),
                ContentScale.Crop, retainKey = artworkConfig, retainOnFailure = false, fadeMillis = 300,
                loadDelayMs = 400L, backgroundVod = true)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                listOf(C.Background.copy(alpha = 0.91f), C.Background.copy(alpha = 0.75f),
                    C.Background.copy(alpha = 0.56f)))))
        }
        Column(Modifier.fillMaxSize()) {
            val part = partInfo.takeIf { showEpisodes }
            if (part != null) VodPartSelectionInfo(selected, part, Modifier.fillMaxWidth().height(infoHeight), artworkConfig)
            else VodSelectionInfo(if (card != null) selected else listed.copy(providerMetadata = VodMetadata()),
                Modifier.fillMaxWidth().height(infoHeight), seasonCount = seasonCount)
            // The focusable grid is exactly one row tall. The next-row preview
            // is a separate, non-focusable layer and cannot influence scroll offsets.
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                val rowHeight = posterRowHeight
                if (expanded || slide > 0f) {
                    val seriesLayout = vodSeriesActionLayout((posterRowHeight + previewSpace).value)
                    val top = if (target.kind == MediaKind.SERIES) seriesLayout.top.dp else 56.dp
                    Box(Modifier.align(Alignment.TopStart).fillMaxWidth()
                        .padding(start = 52.dp, top = top, end = 16.dp, bottom = 8.dp)
                        .graphicsLayer { alpha = slide }) {
                        if (showEpisodes) {
                            EpisodeBrowser(repository, target, onEpisodePlay, actionFocus, seasonFocus,
                                inline = true, inlineEpisodeWidth = seriesLayout.episodeWidth.dp,
                                sharedLoad = seasonLoad, onRetryShared = { seasonRevision++ },
                                position = episodePosition, onPosition = onEpisodePosition,
                                seriesItem = listed.copy(enrichment = null), onPartInfo = { partInfo = it }) { seasonsReady = it }
                        } else {
                            VodActionButtons(selected, actionFocus, expanded && restoreFocusAllowed,
                                onWatch = onWatch, favoritesEnabled = repository is PlayableVodRepository)
                        }
                    }
                }
                Column(Modifier.fillMaxSize().graphicsLayer { translationY = size.height * slide }.clipToBounds()) {
                    LazyVerticalGrid(columns = GridCells.Fixed(VOD_POSTER_COLUMNS),
                        modifier = Modifier.fillMaxWidth().height(rowHeight).clipToBounds(),
                        state = grid, horizontalArrangement = Arrangement.spacedBy(D.CardGap),
                        verticalArrangement = Arrangement.spacedBy(D.CardGap),
                        userScrollEnabled = false,
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                items(rows, key = { vodGridKey(it.key) }) { item ->
                    val ready = prepared[item.key]?.takeIf { it.matches(item) }
                    val displayItem = ready?.item ?: item.copy(enrichment = null)
                    PosterCard(displayItem, (if (item.key == focusTarget) Modifier.focusRequester(focus) else Modifier)
                        .height(rowHeight).focusProperties { canFocus = !expanded && slide == 0f }
                        .onFocusChanged { if (it.isFocused && !expanded) {
                            if (pendingTarget == item.key) pendingIndex = null
                            onFocus(item.key)
                        } }
                        .onPreviewKeyEvent { event ->
                            val index = grid.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.key == vodGridKey(item.key) }?.index ?: -1
                            val leftEdge = event.key == Key.DirectionLeft && index >= 0 && index % VOD_POSTER_COLUMNS == 0
                            val rightEdge = event.key == Key.DirectionRight && index >= 0 &&
                                index % VOD_POSTER_COLUMNS == VOD_POSTER_COLUMNS - 1
                            val down = event.key == Key.DirectionDown && index >= 0
                            val up = event.key == Key.DirectionUp && index >= VOD_POSTER_COLUMNS
                            val handled = leftEdge || rightEdge || down || up
                            val native = event.nativeKeyEvent
                            val direction = event.key == Key.DirectionLeft || event.key == Key.DirectionRight ||
                                event.key == Key.DirectionUp || event.key == Key.DirectionDown
                            if (!direction) return@onPreviewKeyEvent false
                            when (event.type) {
                                KeyEventType.KeyDown -> {
                                    directionPress.down(item.key, native.keyCode, native.downTime,
                                        native.repeatCount, handled)
                                    if (!rightEdge && !down && !up) pendingIndex = null
                                }
                                KeyEventType.KeyUp -> {
                                    val startedHere = directionPress.up(item.key, native.keyCode,
                                        native.downTime, native.isCanceled)
                                    if (startedHere && !expanded && slide == 0f && restoreFocusAllowed) {
                                        if (leftEdge) { pendingIndex = null; onCategories() }
                                        if (rightEdge) pendingIndex = vodRightWrap(index, rows.size, hasMore)
                                        if (down || up) pendingIndex = vodVerticalTarget(index, rows.size, down, hasMore)
                                    }
                                }
                            }
                            handled
                        }, appearance, onContext, artworkIdentity = artworkConfig, artworkReady = ready != null || earlyPoster(item)) { onSelect(item.key) }
                        }
                    }
                    if (peek > 0.dp) {
                        Spacer(Modifier.height(D.CardGap))
                        val next = vodNextRowItems(rows, focusedRow)
                        if (next.isNotEmpty()) Box(Modifier.fillMaxWidth().height(peek).clipToBounds()) {
                            Row(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                                .height(rowHeight).padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(D.CardGap)) {
                                repeat(VOD_POSTER_COLUMNS) { column ->
                                    val item = next.getOrNull(column)
                                    if (item == null) Spacer(Modifier.weight(1f))
                                    else Box(Modifier.weight(1f).fillMaxHeight()
                                        .background(C.Navigation, D.PosterShape).padding(5.dp)) {
                                        val ready = prepared[item.key]?.takeIf { it.matches(item) }
                                        if (ready != null || earlyPoster(item)) VodPoster(ready?.item ?: item.copy(enrichment = null),
                                            Modifier.fillMaxWidth().height((rowHeight - 34.dp).coerceAtLeast(0.dp)),
                                            contentScale = ContentScale.Fit, artworkIdentity = artworkConfig, loadDelayMs = 400L, visiblePeek = true)
                                        else Box(Modifier.fillMaxWidth().height((rowHeight - 34.dp).coerceAtLeast(0.dp))
                                            .background(C.Raised, D.PosterShape))
                                    }
                                }
                            }
                            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                                C.Background.copy(alpha = 0.15f), C.Background.copy(alpha = 0.90f)))))
                        } else Spacer(Modifier.height(peek))
                    }
                }
            }
        }
    }
    LaunchedEffect(grid, pendingIndex, rows.size, hasMore, expanded, restoreFocusAllowed, searchFocused) {
        val index = pendingIndex ?: return@LaunchedEffect
        if (expanded || !restoreFocusAllowed || searchFocused || (index >= rows.size && !hasMore)) {
            pendingIndex = null
            return@LaunchedEffect
        }
        if (index >= rows.size) return@LaunchedEffect
        grid.scrollToItem(vodRowStart(index))
        repeat(10) {
            withFrameNanos { }
            if (runCatching { val result: Any? = focus.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect
        }
        pendingIndex = null
    }
    LaunchedEffect(grid, focusedRow, restoreFocusAllowed, searchFocused, expanded, pendingIndex) {
        if (!restoreFocusAllowed || searchFocused || expanded || pendingIndex != null || focusedRow < 0) return@LaunchedEffect
        // Observe late focus relocation too, not just the first idle frame.
        snapshotFlow { Triple(grid.isScrollInProgress, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) }
            .collect { (scrolling, index, offset) ->
                if (!scrolling && (index != focusedRow || offset != 0)) grid.scrollToItem(focusedRow)
            }
    }
    LaunchedEffect(showEpisodes, seasonsReady, seasonLoad, restoreFocusAllowed, searchFocused, target) {
        if (!showEpisodes || !restoreFocusAllowed || searchFocused) return@LaunchedEffect
        if (seasonsReady && episodePosition?.series == target && episodePosition.episode != null &&
            (seasonLoad as? VodLoad.Ready)?.data?.any { it.number == episodePosition.season } == true)
            return@LaunchedEffect
        repeat(10) {
            withFrameNanos { }
            if (runCatching { val result: Any? = seasonFocus.requestFocus(); result != false }.getOrDefault(false))
                return@LaunchedEffect
        }
    }
    LaunchedEffect(grid, restoreFocusAllowed, expanded, showEpisodes) {
        if (!restoreFocusAllowed || editingSearch) return@LaunchedEffect
        if (showEpisodes) return@LaunchedEffect
        if (expanded) {
            repeat(10) {
                withFrameNanos { }
                if (runCatching { val result: Any? = actionFocus.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect
            }
            return@LaunchedEffect
        }
        snapshotFlow { slide }.first { it == 0f }
        if (editingSearch) return@LaunchedEffect
        val index = rows.indexOfFirst { it.key == target }
        if (index >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.index == index })
            grid.scrollToItem(vodRowStart(index))
        repeat(10) {
            withFrameNanos { }
            if (editingSearch || runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

@Composable
private fun PosterCard(item: VodItem, modifier: Modifier, appearance: AppearancePreferences,
                       onContext: (ContextTarget<VodItem>) -> Unit, posterOverride: String? = null,
                       ratingOverride: Double? = null, artworkIdentity: Any? = null,
                       artworkReady: Boolean = true, onClick: () -> Unit) {
    val contextFocus = remember(item.key) { FocusRequester() }
    Button(onClick = onClick, modifier = modifier.focusRequester(contextFocus).contextPress(onClick) { onContext(ContextTarget(item, contextFocus)) }
        .returnFocus().fillMaxWidth().lunaFocusFrame(D.PosterShape).testTag("vod_" + item.key.mediaId),
        shape = ButtonDefaults.shape(shape = D.PosterShape),
        border = app.lunatv.player.ui.theme.lunaButtonBorder(),
        colors = lunaButtonColors(),
        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(5.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (artworkReady) VodPoster(item, Modifier.matchParentSize(), posterOverride, ContentScale.Fit, artworkIdentity)
                else Box(Modifier.matchParentSize().background(C.Raised, D.PosterShape))
                val rating = (ratingOverride ?: item.rating).takeIf { artworkReady }?.takeIf { it.isFinite() && it in 0.0..10.0 }
                if (appearance.showRating && rating != null) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.70f)).padding(vertical = 3.dp),
                        contentAlignment = Alignment.Center) {
                        Text("★ " + formatVodRating(rating), color = C.Text, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
            Text(item.title, modifier = Modifier.height(20.dp), maxLines = 1,
                overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun VodPoster(item: VodItem, modifier: Modifier, posterOverride: String? = null,
                      contentScale: ContentScale = ContentScale.Crop, artworkIdentity: Any? = null,
                      loadDelayMs: Long = 0L, visiblePeek: Boolean = false) {
    RemoteArtwork("vod:${item.key.sourceId}", listOfNotNull(posterOverride, item.enrichment?.poster, item.providerMetadata.poster).distinct(),
        VOD_ROOT_POSTER_SIDE, modifier, contentScale, retainKey = artworkIdentity?.let { item.key to it },
        // The clipped row is visible UI, not speculative lookahead. It may
        // use the normal LRU even when the spare-capacity prefetch gate is closed.
        loadDelayMs = loadDelayMs, backgroundVod = visiblePeek, observeVodCache = visiblePeek) {
        Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 12.sp)
    }
}

@Composable
internal fun VodDetails(repository: VodCatalogRepository, key: VodKey, onPlay: ((VodKey) -> Unit)?,
                        position: VodEpisodePosition? = null,
                        onPosition: ((VodEpisodePosition) -> Unit)? = null,
                        listedItem: VodItem? = null) {
    var revision by remember(repository, key) { mutableIntStateOf(0) }
    val load = loadVod(repository, key, revision, listedItem) {
        VodPagePolicy.details(key, if (listedItem != null) repository.details(listedItem) else repository.details(key))
    }
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val tmdb by graph.tmdb.preferences.collectAsStateWithLifecycle(initialValue = null)
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val locale = configuration.locales[0].toLanguageTag()
    val providerItem = (load as? VodLoad.Ready)?.data
    val policies by graph.tmdb.sourcePolicies.collectAsStateWithLifecycle(initialValue = null)
    val policy = policies?.get(key.sourceId) ?: TmdbEnrichmentPolicy()
    val policyReady = policies != null
    val metadata = loadVod(providerItem, tmdb, locale, policy, policyReady) {
        val prefs = tmdb
        if (providerItem != null && prefs != null && prefs.active && repository.supportsTmdb(key) &&
            policyReady && policy.enabled) {
            val unavailable = graph.artwork.failedProviderArtwork(providerItem, policy)
            val result = if (policy.needsLookup(providerItem, unavailable = unavailable))
                graph.tmdb.lookup(providerItem, prefs, locale, policy) else null
            val selected = policy.select(providerItem, result?.metadata, unavailable)
            graph.tmdb.diagnostics.applied(key.sourceId, selected.appliedFields(), selected.fallbackFields(unavailable))
            result to selected
        } else null
    }
    val first = remember(key) { FocusRequester() }
    val seasonFocus = remember(key) { FocusRequester() }
    var seasonsReady by remember(key) { mutableStateOf(false) }
    val detailList = rememberLazyListState()
    val restoringEpisode = position?.takeIf { it.series == key }?.episode
    LaunchedEffect(key, load, restoringEpisode) {
        if (key.kind == MediaKind.SERIES && load is VodLoad.Ready && restoringEpisode != null)
            detailList.scrollToItem(1)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (load) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> RetryVod { revision++ }
            is VodLoad.Ready -> {
                val tmdbResult = (metadata as? VodLoad.Ready)?.data
                val item = load.data.copy(enrichment = tmdbResult?.second)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = detailList,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        VodHero(item, onPlay, Modifier.focusRequester(first).focusProperties {
                            down = if (seasonsReady) seasonFocus else FocusRequester.Default
                        })
                        if (tmdb?.active == true && repository.supportsTmdb(key) && policy.enabled) {
                            val label = when (metadata) {
                                VodLoad.Loading -> R.string.tmdb_checking
                                VodLoad.Failed -> R.string.tmdb_invalid_response
                                is VodLoad.Ready -> tmdbResult?.first?.status?.messageRes() ?: R.string.tmdb_not_checked
                            }
                            Text(stringResource(label), color = C.Secondary, fontSize = 12.sp)
                        }
                        LaunchedEffect(key) {
                            if (position?.series == key && position?.episode != null) return@LaunchedEffect
                            repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
                        }
                    }
                    if (key.kind == MediaKind.SERIES) item {
                        EpisodeBrowser(repository, key, onPlay, first, seasonFocus,
                            position = position, onPosition = onPosition, directPlay = true,
                            seriesItem = load.data.copy(enrichment = null)) { seasonsReady = it }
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

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun EpisodeBrowser(repository: VodCatalogRepository, series: VodKey, onPlay: ((VodKey) -> Unit)?,
                           heroFocus: FocusRequester, seasonFocus: FocusRequester,
                           inline: Boolean = false, inlineEpisodeWidth: Dp = 150.dp,
                           directPlay: Boolean = false,
                           sharedLoad: VodLoad<List<VodSeason>>? = null,
                           onRetryShared: (() -> Unit)? = null, position: VodEpisodePosition? = null,
                           onPosition: ((VodEpisodePosition) -> Unit)? = null,
                           seriesItem: VodItem? = null, onPartInfo: ((VodPartInfo) -> Unit)? = null,
                           favoriteEmbedded: Boolean = false, onReady: (Boolean) -> Unit) {
    var revision by remember(repository, series) { mutableIntStateOf(0) }
    val load = sharedLoad ?: loadVod(repository, series, revision) {
        if (seriesItem != null) repository.seasons(seriesItem) else repository.seasons(series)
    }
    val ready = load is VodLoad.Ready && load.data.isNotEmpty()
    SideEffect { onReady(ready) }
    DisposableEffect(Unit) { onDispose { onReady(false) } }
    val statusFocus = if (inline || favoriteEmbedded) Modifier.focusRequester(seasonFocus).focusProperties {
        up = if (favoriteEmbedded) heroFocus else FocusRequester.Cancel
        down = FocusRequester.Cancel
    } else Modifier
    LaunchedEffect(favoriteEmbedded, load is VodLoad.Ready) {
        if (favoriteEmbedded && load !is VodLoad.Ready) {
            repeat(10) {
                withFrameNanos {}
                if (runCatching { val result: Any? = seasonFocus.requestFocus(); result != false }.getOrDefault(false))
                    return@LaunchedEffect
            }
        }
    }
    when (load) {
        VodLoad.Loading -> Text(stringResource(R.string.ui_loading),
            modifier = if (inline || favoriteEmbedded) statusFocus.focusable() else Modifier, color = C.Secondary)
        VodLoad.Failed -> RetryVod(statusFocus) { if (onRetryShared != null) onRetryShared() else revision++ }
        is VodLoad.Ready -> {
            val seasons = load.data.distinctBy { it.number }.sortedBy { it.number }
            if (seasons.isEmpty()) {
                Text(stringResource(R.string.ui_vod_empty),
                    modifier = if (inline || favoriteEmbedded) statusFocus.focusable() else Modifier, color = C.Secondary)
                return
            }
            val savedPosition = position?.takeIf { it.series == series && seasons.any { row -> row.number == it.season } }
            var number by rememberSaveable(series.sourceId, series.mediaId) { mutableIntStateOf(seasons.first().number) }
            val active = (savedPosition?.season ?: number).takeIf { saved -> seasons.any { it.number == saved } }
                ?: seasons.first().number
            var lastSeasonFocus by remember(series) { mutableIntStateOf(active) }
            val seasonTarget = lastSeasonFocus.takeIf { saved -> seasons.any { it.number == saved } } ?: active
            val episodeFocus = remember(active) { FocusRequester() }
            var episodesReady by remember(active) { mutableStateOf(false) }
            val seasonList = rememberLazyListState()
            LaunchedEffect(seasons) {
                seasonList.scrollToItem(seasons.indexOfFirst { it.number == active }.coerceAtLeast(0))
                if (favoriteEmbedded && savedPosition?.episode == null) {
                    repeat(10) {
                        withFrameNanos {}
                        if (runCatching { val result: Any? = seasonFocus.requestFocus(); result != false }.getOrDefault(false))
                            return@LaunchedEffect
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (seasons.any(VodSeason::partialList))
                    Text(stringResource(R.string.vportal_seasons_partial), color = C.Secondary, fontSize = 12.sp)
                LazyRow(modifier = Modifier.fillMaxWidth(), state = seasonList,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = if (inline) PaddingValues(bottom = 6.dp) else PaddingValues(vertical = 3.dp)) {
                    items(seasons, key = { it.number }) { season ->
                        TvButton(season.title ?: stringResource(R.string.ui_season, season.number),
                            {
                                number = season.number
                                if (active != season.number) onPosition?.invoke(VodEpisodePosition(series, season.number))
                            },
                            Modifier.then(if (season.number == seasonTarget) Modifier.focusRequester(seasonFocus) else Modifier)
                                .onFocusChanged { if (it.isFocused) lastSeasonFocus = season.number }
                                .focusProperties {
                                    up = if (favoriteEmbedded) heroFocus else if (inline) FocusRequester.Cancel else FocusRequester.Default
                                    down = if (episodesReady) episodeFocus else if (inline) FocusRequester.Cancel else FocusRequester.Default
                                    if (season.number == seasons.first().number) left = FocusRequester.Cancel
                                    if (season.number == seasons.last().number) right = FocusRequester.Cancel
                                }, selected = active == season.number)
                    }
                }
                key(active) { EpisodePage(repository, series, seasons.first { it.number == active }, onPlay, seasonFocus, episodeFocus,
                    playOnSelect = inline || directPlay, cardWidth = inlineEpisodeWidth,
                    restoreEpisode = savedPosition?.takeIf { it.season == active }?.episode,
                    seriesItem = seriesItem, onPartInfo = onPartInfo) { episodesReady = it } }
            }
        }
    }
}

@Composable
private fun episodeDisplayTitle(episode: VodItem): String =
    episode.episodeVariant?.let { stringResource(R.string.vportal_episode_variant, episode.title, it) }
        ?: episode.title

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EpisodePage(repository: VodCatalogRepository, series: VodKey, seasonRow: VodSeason, onPlay: ((VodKey) -> Unit)?,
                        seasonFocus: FocusRequester, episodeFocus: FocusRequester,
                        playOnSelect: Boolean = false, cardWidth: Dp = 150.dp,
                        restoreEpisode: VodKey? = null, seriesItem: VodItem? = null,
                        onPartInfo: ((VodPartInfo) -> Unit)? = null, onReady: (Boolean) -> Unit) {
    val season = seasonRow.number
    var feed by remember(repository, series, season) { mutableStateOf(VodFeed()) }
    var loading by remember(repository, series, season) { mutableStateOf(false) }
    var failed by remember(repository, series, season) { mutableStateOf(false) }
    var revision by remember(repository, series, season) { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    var pendingRestore by remember(series, season, restoreEpisode) { mutableStateOf(restoreEpisode != null) }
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

    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.tmdb.preferences.collectAsStateWithLifecycle(initialValue = null)
    val policies by graph.tmdb.sourcePolicies.collectAsStateWithLifecycle(initialValue = null)
    val policy = policies?.get(series.sourceId) ?: TmdbEnrichmentPolicy()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].toLanguageTag()
    val expected = prefs?.takeIf { it.active && policies != null && policy.enabled && repository.supportsTmdb(series) }
    // Key the fetch only by matching inputs, not by changes to description or artwork.
    val parent = seriesItem?.takeIf { it.key == series }?.let {
        it.copy(providerMetadata = VodMetadata(title = it.providerMetadata.title,
            originalTitle = it.providerMetadata.originalTitle, year = it.providerMetadata.year,
            externalIds = it.providerMetadata.externalIds), enrichment = null)
    }
    val imageFailures = remember(series, season, expected, policy, locale) { mutableStateMapOf<VodKey, Set<TmdbField>>() }
    var seasonPosterFailed by remember(series, season, expected, policy, locale) { mutableStateOf(false) }
    LaunchedEffect(expected, policy, seasonRow, feed.items) {
        if (expected == null) return@LaunchedEffect
        val poster = seasonRow.providerMetadata.poster
        if (policy.mode(TmdbField.POSTER) == TmdbFieldMode.MISSING && ArtworkPolicy.url(poster) != null) {
            withTimeoutOrNull(1200L) { graph.artwork.load("vod:${series.sourceId}", listOf(poster), 256) }
            seasonPosterFailed = graph.artwork.knownUnavailable("vod:${series.sourceId}", poster, 256)
        }
        if (policy.mode(TmdbField.EPISODE_STILL) != TmdbFieldMode.MISSING) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.index } }.collectLatest { visible ->
            val start = visible.minOrNull() ?: 0
            val end = minOf(feed.items.size, (visible.maxOrNull() ?: start) + 5)
            if (start !in 0..end) return@collectLatest
            for (episode in feed.items.subList(start, end).take(12)) {
                if (imageFailures.containsKey(episode.key)) continue
                val failed = graph.artwork.failedProviderArtwork(episode, policy, probeBackdrop = false)
                if (failed.isNotEmpty()) imageFailures[episode.key] = failed
            }
            while (imageFailures.size > 128) imageFailures.remove(imageFailures.keys.first())
        }
    }
    val seasonUnavailable = if (seasonPosterFailed) setOf(TmdbField.POSTER) else emptySet()
    val needsSeason = policy.needsSeasonLookup(seasonRow, seasonUnavailable)
    val needed = expected != null && parent != null &&
        (needsSeason || feed.items.any { policy.needsLookup(it, unavailable = imageFailures[it.key].orEmpty()) })
    val metadataLoad = loadVod(parent, season, expected, policy, locale, needed) {
        if (!needed || expected == null || parent == null) null
        else {
            delay(300)
            graph.tmdb.lookupSeason(parent, season, expected, policy, locale)
        }
    }
    val raw = (metadataLoad as? VodLoad.Ready)?.data?.takeIf { it.number == season }
    val seasonExtra = policy.selectSeason(seasonRow, raw?.metadata, seasonUnavailable)
    val seasonMeta = seasonRow.providerMetadata.let { provider ->
        VodMetadata(title = seasonExtra?.title ?: provider.title ?: seasonRow.title,
            overview = seasonExtra?.overview ?: provider.overview,
            year = seasonExtra?.year ?: provider.year, rating = seasonExtra?.rating ?: provider.rating,
            poster = seasonExtra?.poster ?: provider.poster)
    }
    val seasonLabel = stringResource(R.string.ui_season, season)
    val seasonInfo = VodPartInfo(seasonLabel, seasonMeta.title?.takeUnless { it.equals(seasonLabel, true) },
        seasonMeta, seasonPoster = seasonMeta.poster, providerPoster = seasonRow.providerMetadata.poster)
    val imageConfig = remember(expected, policy, locale) { Any() }
    val failedImages = imageFailures.toMap()
    val displayRows = remember(feed.items, raw, policy, failedImages) {
        feed.items.map { episode ->
            episode.copy(enrichment = policy.select(episode, raw?.forEpisode(series, episode),
                failedImages[episode.key].orEmpty()))
        }
    }
    val countedSeason = remember(series, season, expected, policy, locale) { mutableSetOf<VodMetadata>() }
    val countedEpisodes = remember(series, season, expected, policy, locale) { mutableMapOf<VodKey, VodMetadata>() }
    LaunchedEffect(seasonExtra, displayRows, raw, failedImages, seasonUnavailable) {
        if (raw == null) return@LaunchedEffect
        if (seasonExtra != null && countedSeason.add(seasonExtra)) {
            graph.tmdb.diagnostics.applied(series.sourceId, seasonExtra.appliedFields(),
                seasonExtra.fallbackFields(seasonUnavailable))
        }
        for (episode in displayRows) {
            val extra = episode.enrichment ?: continue
            if (countedEpisodes[episode.key] == extra) continue
            countedEpisodes[episode.key] = extra
            graph.tmdb.diagnostics.applied(series.sourceId, extra.appliedFields(),
                extra.fallbackFields(failedImages[episode.key].orEmpty()))
        }
        while (countedEpisodes.size > 512) countedEpisodes.remove(countedEpisodes.keys.first())
    }
    var selectedEpisode by remember(series, season) { mutableStateOf<VodKey?>(null) }
    var focusedEpisode by remember(series, season) { mutableStateOf<VodKey?>(null) }
    var episodeHasFocus by remember(series, season) { mutableStateOf<VodKey?>(null) }
    val focusedItem = displayRows.firstOrNull { it.key == episodeHasFocus }
    val focusedLabel = focusedItem?.episode?.let { stringResource(R.string.ui_episode, season, it) }
    val currentPart = if (focusedItem != null) {
        val provider = focusedItem.providerMetadata
        val extra = focusedItem.enrichment
        VodPartInfo(focusedLabel ?: seasonLabel, episodeDisplayTitle(focusedItem),
            VodMetadata(overview = focusedItem.overview, rating = focusedItem.rating, year = focusedItem.year,
                runtimeMinutes = extra?.runtimeMinutes ?: provider.runtimeMinutes,
                cast = extra?.cast?.takeIf { it.isNotEmpty() } ?: provider.cast,
                directors = extra?.directors?.takeIf { it.isNotEmpty() } ?: provider.directors))
    } else seasonInfo
    SideEffect { onPartInfo?.invoke(currentPart) }
    if (!playOnSelect) {
        seasonInfo.title?.let { Text(it, color = C.Text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        seasonMeta.overview?.let { Text(it, color = C.Secondary, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }

    LaunchedEffect(restoreEpisode, feed.items.size, feed.started, feed.hasMore, loading, failed, pendingRestore) {
        if (!pendingRestore || loading) return@LaunchedEffect
        val index = feed.items.indexOfFirst { it.key == restoreEpisode }
        if (index >= 0) {
            list.scrollToItem(index)
            repeat(10) {
                withFrameNanos { }
                if (runCatching { val result: Any? = episodeFocus.requestFocus(); result != false }.getOrDefault(false)) {
                    pendingRestore = false
                    return@LaunchedEffect
                }
            }
            pendingRestore = false
            runCatching { seasonFocus.requestFocus() }
        } else if (failed || !feed.hasMore) {
            pendingRestore = false
            runCatching { seasonFocus.requestFocus() }
        } else if (feed.started) revision++
    }
    if (feed.items.isEmpty()) {
        when {
            failed -> RetryVod { revision++ }
            loading || !feed.started -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            else -> Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
        }
    } else {
            val target = restoreEpisode?.takeIf { pendingRestore && feed.items.any { row -> row.key == it } }
                ?: focusedEpisode ?: feed.items.first().key
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
                items(displayRows, key = { it.key.mediaId }) { episode ->
                    Button(onClick = {
                        if (playOnSelect && onPlay != null) onPlay(episode.key)
                        else selectedEpisode = episode.key
                    },
                        modifier = Modifier.width(cardWidth).returnFocus()
                            .then(if (episode.key == target) Modifier.focusRequester(episodeFocus) else Modifier)
                            .focusProperties {
                                up = seasonFocus
                                if (playOnSelect) {
                                    down = FocusRequester.Cancel
                                    if (episode.key == feed.items.first().key) left = FocusRequester.Cancel
                                    if (episode.key == feed.items.last().key) right = FocusRequester.Cancel
                                }
                            }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focusedEpisode = episode.key
                                    episodeHasFocus = episode.key
                                } else if (episodeHasFocus == episode.key) episodeHasFocus = null
                            }
                            .lunaFocusFrame(D.PosterShape, selected = episode.key == selectedEpisode),
                        shape = ButtonDefaults.shape(shape = D.PosterShape),
        border = app.lunatv.player.ui.theme.lunaButtonBorder(),
                        colors = lunaButtonColors(selected = episode.key == selectedEpisode),
                        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(5.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                                RemoteArtwork("vod:${episode.key.sourceId}", listOfNotNull(episode.enrichment?.backdrop,
                                    episode.providerMetadata.backdrop, episode.providerMetadata.poster).distinct(), 256,
                                    Modifier.matchParentSize(), ContentScale.Crop, retainKey = episode.key to imageConfig)
                                episode.rating?.takeIf { it.isFinite() && it > 0.0 && it <= 10.0 }?.let {
                                    Text("★ " + formatVodRating(it), color = C.Text, fontSize = 11.sp,
                                        modifier = Modifier.align(Alignment.BottomEnd)
                                            .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 4.dp, vertical = 2.dp))
                                }
                            }
                            Text(episodeDisplayTitle(episode), color = C.Text, maxLines = if (playOnSelect) 1 else 2,
                                modifier = if (playOnSelect) Modifier.height(20.dp) else Modifier,
                                overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        }
                    }
                }
            }
            displayRows.firstOrNull { it.key == selectedEpisode }?.let { episode ->
                Text(episodeDisplayTitle(episode), color = C.Text)
                episode.overview?.let { Text(it, color = C.Secondary, fontSize = 13.sp) }
                TvButton(stringResource(R.string.ui_watch), { onPlay?.invoke(episode.key) },
                    Modifier.focusProperties { up = episodeFocus }, enabled = onPlay != null)
            }
            if (failed) RetryVod { revision++ }
            else if (loading) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 12.sp)
            LaunchedEffect(feed.items.size, feed.hasMore, loading, failed, pendingRestore) {
                if (feed.hasMore && !loading && !failed && !pendingRestore) {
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
