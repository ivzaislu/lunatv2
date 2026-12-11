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
import app.lunatv.core.LibraryKey
import app.lunatv.core.PlaylistListing
import app.lunatv.core.VodItem
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.lunatv.core.AppearancePreferences
import app.lunatv.player.LunaApplication
import app.lunatv.player.ui.guide.GuideScreen
import app.lunatv.core.SourceKind
import app.lunatv.core.ArchiveHistoryItem
import app.lunatv.core.ArchiveHistoryPolicy
import app.lunatv.core.ArchiveBookmarkTime
import kotlinx.coroutines.delay
import app.lunatv.core.WatchProgress
import app.lunatv.player.R
import app.lunatv.player.data.LibraryEntry
import app.lunatv.player.data.LibrarySnapshot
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
    ALL(R.string.ui_all), TV(R.string.nav_tv), MOVIES(R.string.nav_movies), SERIES(R.string.nav_series), ARCHIVE(R.string.library_archive);
    fun includes(kind: MediaKind) = when (this) {
        ALL -> true
        TV -> kind == MediaKind.LIVE
        MOVIES -> kind == MediaKind.MOVIE
        SERIES -> kind == MediaKind.SERIES || kind == MediaKind.EPISODE
        ARCHIVE -> false
    }
    fun includesArchive() = this == ALL || this == TV || this == ARCHIVE
}

internal enum class FavoriteCategory(val label: Int) {
    TV(R.string.nav_tv), ARCHIVE(R.string.library_archive), MOVIES(R.string.nav_movies),
    SERIES(R.string.nav_series), VPORTAL(R.string.source_vportal)
}
internal fun favoriteCategory(kind: MediaKind, sourceKind: SourceKind?): FavoriteCategory =
    if (kind == MediaKind.LIVE) FavoriteCategory.TV
    else if (sourceKind == SourceKind.VPORTAL) FavoriteCategory.VPORTAL
    else if (kind == MediaKind.MOVIE) FavoriteCategory.MOVIES else FavoriteCategory.SERIES

private sealed interface LibraryDisplayRow {
    val key: String
    val timestamp: Long
    data class Regular(val entry: LibraryEntry, override val timestamp: Long) : LibraryDisplayRow {
        override val key get() = "regular:" + entry.item.key.digest
    }
    data class Archive(val item: ArchiveHistoryItem, val progress: WatchProgress,
                       override val timestamp: Long) : LibraryDisplayRow {
        override val key get() = "archive:" + item.key.digest
    }
}

@Composable
internal fun LibraryScreen(favorite: Boolean, onPlayback: (PlaybackLaunch) -> Unit,
                           vm: LibraryViewModel = viewModel()) {
    val error by vm.error.collectAsStateWithLifecycle()
    val flow = remember(vm) { vm.snapshots.map<LibrarySnapshot, VodLoad<LibrarySnapshot>> { VodLoad.Ready(it) }
        .catch { emit(VodLoad.Failed) } }
    val state by flow.collectAsStateWithLifecycle(initialValue = VodLoad.Loading)
    var confirm by remember(favorite) { mutableStateOf(false) }
    var filter by rememberSaveable(favorite) { mutableStateOf(LibraryFilter.ALL) }
    var category by rememberSaveable { mutableStateOf(FavoriteCategory.TV) }
    var selectedVod by rememberSaveable { mutableStateOf<String?>(null) }
    var favoriteGuide by rememberSaveable { mutableStateOf(false) }
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val appearance by graph.settings.appearance.collectAsStateWithLifecycle(initialValue = AppearancePreferences())
    val info by vm.favoriteInfo.collectAsStateWithLifecycle()
    val infoLoading by vm.infoLoading.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val snapshot = (state as? VodLoad.Ready)?.data
    val selectedEntry = snapshot?.entries?.firstOrNull { favorite && it.favoriteAt != null && it.item.key.digest == selectedVod }
    val catalogs by vm.catalogSources.collectAsStateWithLifecycle(initialValue = null)
    val channelKeys = remember(favorite, category, snapshot) {
        if (!favorite || snapshot == null) emptyList()
        else when (category) {
            FavoriteCategory.TV -> snapshot.entries.filter { it.favoriteAt != null && it.item.key.kind == MediaKind.LIVE }
                .sortedByDescending { it.favoriteAt }.map { it.item.key }
            FavoriteCategory.ARCHIVE -> snapshot.archiveFavorites.map {
                LibraryKey(it.item.key.channel.sourceId, MediaKind.LIVE, it.item.key.channel.mediaId)
            }.distinct()
            else -> emptyList()
        }
    }
    var channelRows by remember(channelKeys, catalogs) { mutableStateOf<Map<LibraryKey, PlaylistListing>?>(null) }
    LaunchedEffect(channelKeys, catalogs) {
        channelRows = if (channelKeys.isEmpty()) emptyMap()
            else catalogs?.let { vm.favoriteChannels(channelKeys, it) }
    }
    val kinds = if (favorite) {
        val loaded by vm.sourceKinds.collectAsStateWithLifecycle(initialValue = null)
        loaded
    } else emptyMap()
    var context by remember(favorite, filter, category) { mutableStateOf<ContextTarget<LibraryEntry>?>(null) }
    val first = remember(favorite) { FocusRequester() }
    val list = remember(favorite, filter, category) { LazyListState() }
    DisposableEffect(vm, favorite) { onDispose { vm.cancelLaunch() } }
    val series by vm.series.collectAsStateWithLifecycle()
    val position by vm.position.collectAsStateWithLifecycle()
    val availableSeries by vm.seriesSources.collectAsStateWithLifecycle(initialValue = null)
    val openingSeries by vm.openingSeries.collectAsStateWithLifecycle()
    val route = series?.takeIf { favorite && selectedEntry?.item?.key == LibraryKey.vod(it.key) }
    val seriesOpening = favorite && openingSeries != null && openingSeries == selectedEntry?.item?.key
    val seriesExpanded = route != null || seriesOpening
    LaunchedEffect(snapshot != null, selectedVod, series, availableSeries) {
        val active = series
        if (favorite && snapshot != null && active != null &&
            (selectedEntry?.item?.key != LibraryKey.vod(active.key) ||
                availableSeries?.contains(active.source) == false)) vm.closeSeries()
    }
    val drawer = LocalLeftDrawer.current
    var archiveNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(favorite, category) {
        if (favorite && category == FavoriteCategory.ARCHIVE) {
            while (true) {
                archiveNow = System.currentTimeMillis()
                delay(30_000L)
            }
        }
    }
    val guideRows = remember(channelRows, channelKeys) {
        channelKeys.mapNotNull { channelRows?.get(it) }
    }
    val showFavoriteGuide = favorite && favoriteGuide && category == FavoriteCategory.TV && guideRows.isNotEmpty()
    HideCompactNavigation(route != null || selectedEntry != null || showFavoriteGuide || confirm || context != null)
    val favoriteSnapshot = (state as? VodLoad.Ready)?.data?.takeIf { favorite && kinds != null }
    val categoryRows = if (favorite) FavoriteCategory.entries.map { type ->
        val count = favoriteSnapshot?.let { snapshot ->
            if (type == FavoriteCategory.ARCHIVE) snapshot.archiveFavorites.size
            else snapshot.entries.count { it.favoriteAt != null &&
                favoriteCategory(it.item.key.kind, kinds?.get(it.item.key.sourceId)) == type }
        }
        DrawerCategory(type.name, stringResource(type.label) + (count?.let { " ($it)" } ?: ""))
    } else emptyList()
    RegisterDrawerCategories(if (favorite && route == null && selectedEntry == null && !showFavoriteGuide && !confirm && context == null) DrawerCategories(
        stringResource(R.string.ui_categories), categoryRows, category.name,
        { id -> FavoriteCategory.entries.firstOrNull { it.name == id }?.let { category = it } })
        else null)
    if (showFavoriteGuide) {
        val repository = remember(graph, guideRows) { graph.guideRepository(guideRows) }
        GuideScreen(guideRows, guideRows.firstOrNull()?.ref?.stableId,
            onClose = { favoriteGuide = false },
            onWatch = { vm.playFavoriteChannel(LibraryKey.live(it), onPlayback) },
            repository = repository, showNumbers = appearance.showChannelNumbers,
            showLogos = appearance.showChannelLogos, isFavorite = { true },
            onArchive = { row, programme ->
                vm.playArchive(ArchiveHistoryItem.from(programme, row.title), WatchProgress(), onPlayback)
            })
        return
    }
    if (selectedEntry != null) {
        val selected = selectedEntry
        BackHandler(enabled = drawer?.level == null) {
            if (seriesExpanded) vm.closeSeries()
            else { selectedVod = null; vm.closeFavoriteInfo() }
        }
        LaunchedEffect(selected.item.key) {
            if (selected.item.metadata == null) vm.refreshFavoriteInfo(selected, locale)
        }
        FavoriteVodDetails(selected, info?.takeIf { LibraryKey.vod(it.key) == selected.item.key }, infoLoading,
            latestSeriesEpisode(selected.item.key, snapshot?.entries.orEmpty()),
            seriesRoute = route, seriesOpening = seriesOpening, position = position,
            onPosition = { value -> route?.let { vm.selectPosition(it, value) } },
            onEpisodePlay = { key -> route?.let { vm.playSeriesEpisode(it, key, onPlayback) } },
            onWatch = {
                when (favoriteWatchAction(selected.item.key.kind, seriesExpanded)) {
                    FavoriteWatchAction.EXPAND_SERIES -> vm.openSeries(selected)
                    FavoriteWatchAction.COLLAPSE_SERIES -> vm.closeSeries()
                    FavoriteWatchAction.PLAY -> vm.play(selected, onPlayback)
                }
            }, onRefresh = { vm.refreshFavoriteInfo(selected, locale) },
            onRemove = { vm.closeSeries(); vm.remove(selected.item.key, true); selectedVod = null; vm.closeFavoriteInfo() },
            error = error, onDismissError = vm::dismissError)
        return
    }
    BackHandler(enabled = confirm && drawer?.level == null) { confirm = false }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error) {
            Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            TvButton(stringResource(R.string.ui_clear), vm::dismissError)
        }
        when (val load = state) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> Text(stringResource(R.string.ui_library_error), color = C.Secondary)
            is VodLoad.Ready -> {
                val all = if (favorite) load.data.entries.filter { it.favoriteAt != null }.sortedByDescending { it.favoriteAt }
                    else load.data.entries.filter { it.watchedAt != null }.sortedByDescending { it.watchedAt }
                val archives = if (favorite) emptyList() else load.data.archives
                val favoriteArchiveKeys = load.data.archiveFavorites.map { it.item.key }.toSet()
                val regular = if (favorite) {
                    if (kinds == null) emptyList() else all.filter {
                        favoriteCategory(it.item.key.kind, kinds[it.item.key.sourceId]) == category
                    }
                } else all.filter { filter.includes(it.item.key.kind) }
                val archiveRows = if (favorite) {
                    if (category == FavoriteCategory.ARCHIVE) load.data.archiveFavorites.map {
                        LibraryDisplayRow.Archive(it.item, it.progress, it.favoriteAt)
                    } else emptyList()
                } else if (filter.includesArchive()) archives.map {
                    LibraryDisplayRow.Archive(it.item, it.progress, it.watchedAt)
                } else emptyList()
                val rows = (regular.map {
                    LibraryDisplayRow.Regular(it, (if (favorite) it.favoriteAt else it.watchedAt) ?: 0L)
                } + archiveRows).sortedByDescending { it.timestamp }
                if (favorite && category == FavoriteCategory.TV && guideRows.isNotEmpty())
                    TvButton(stringResource(R.string.guide_title), { favoriteGuide = true },
                        Modifier.openMenuOnLeft { drawer?.groups() })
                if (!favorite) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    items(LibraryFilter.entries.filter { !favorite || it != LibraryFilter.ARCHIVE }, key = { it.name }) { type ->
                        val count = all.count { type.includes(it.item.key.kind) } + if (type.includesArchive()) archives.size else 0
                        TvButton(stringResource(type.label) + " · " + count, { filter = type },
                            Modifier.then(if (type == filter) Modifier.focusRequester(first) else Modifier)
                                .openMenuOnLeft(if (type == LibraryFilter.ALL) ({ drawer?.main() }) else null),
                            selected = type == filter)
                    }
                    if (!favorite && (all.isNotEmpty() || archives.isNotEmpty())) item {
                        TvButton(stringResource(R.string.ui_clear_history), { confirm = true })
                    }
                }
                LaunchedEffect(favorite, category, rows.isEmpty(), drawer?.level != null) {
                    if (drawer?.level != null) return@LaunchedEffect
                    repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
                }
                if (confirm) {
                    Text(stringResource(R.string.ui_confirm_clear_history), color = C.Text, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton(stringResource(R.string.ui_clear_history), { vm.clearHistory(); confirm = false })
                        TvButton(stringResource(R.string.cancel), { confirm = false })
                    }
                }
                if (rows.isEmpty()) {
                    Text(stringResource(if (favorite && kinds == null) R.string.ui_loading else R.string.ui_library_empty), color = C.Secondary)
                    if (favorite) TvButton(stringResource(R.string.ui_categories), { drawer?.groups() },
                        Modifier.focusRequester(first).openMenuOnLeft { drawer?.groups() })
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows, key = { it.key }) { row ->
                        if (favorite && row is LibraryDisplayRow.Archive) {
                            val item = row.item
                            val node = remember(item.key) { FocusRequester() }
                            val key = LibraryKey(item.key.channel.sourceId, MediaKind.LIVE, item.key.channel.mediaId)
                            val channel = channelRows?.get(key)
                            val timeState = ArchiveHistoryPolicy.bookmarkTime(item.key, archiveNow)
                            var expired by remember(item.key, channel?.ref, timeState) { mutableStateOf(false) }
                            LaunchedEffect(item.key, channel?.ref, timeState, archiveNow / 60_000L) {
                                if (channel != null && timeState == ArchiveBookmarkTime.FINISHED)
                                    expired = vm.archiveExpired(item, channel)
                            }
                            FavoriteArchiveRow(item, row.progress, channel, timeState,
                                unavailable = expired || channelRows != null && channel == null,
                                modifier = Modifier.then(if (row.key == rows.firstOrNull()?.key)
                                    Modifier.focusRequester(first) else Modifier).focusRequester(node).returnFocus()
                                    .openMenuOnLeft { drawer?.groups() },
                                onWatch = { vm.playArchive(item, row.progress, onPlayback) },
                                onRemove = { vm.removeArchive(item.key, true) })
                        } else if (favorite && row is LibraryDisplayRow.Regular) {
                            val entry = row.entry
                            val node = remember(entry.item.key) { FocusRequester() }
                            val modifier = Modifier.then(if (row.key == rows.firstOrNull()?.key)
                                Modifier.focusRequester(first) else Modifier).focusRequester(node).returnFocus()
                                .openMenuOnLeft { drawer?.groups() }
                            if (entry.item.key.kind == MediaKind.LIVE) {
                                FavoriteChannelRow(entry, channelRows?.get(entry.item.key),
                                    channelRows != null, modifier, showNumbers = appearance.showChannelNumbers,
                                    showLogos = appearance.showChannelLogos,
                                    onWatch = { vm.playFavoriteChannel(entry.item.key, onPlayback) },
                                    onRemove = { vm.remove(entry.item.key, true) })
                            } else {
                                FavoriteVodRow(entry, latestSeriesEpisode(entry.item.key, load.data.entries),
                                    modifier, onOpen = { vm.closeSeries(); selectedVod = entry.item.key.digest },
                                    onRemove = { vm.remove(entry.item.key, true) })
                            }
                        } else if (row is LibraryDisplayRow.Archive) {
                            val item = row.item
                            val node = remember(item.key) { FocusRequester() }
                            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(item.key.startMs))
                            val progress = if (row.progress.completed) stringResource(R.string.ui_library_watched)
                                else row.progress.durationMs?.takeIf { it > 0L }?.let {
                                    stringResource(R.string.ui_library_progress,
                                        (100.0 * row.progress.positionMs / it).toInt().coerceIn(0, 100))
                                }
                            val timeState = if (favorite) ArchiveHistoryPolicy.bookmarkTime(item.key, archiveNow)
                                else ArchiveBookmarkTime.FINISHED
                            val status = when (timeState) {
                                ArchiveBookmarkTime.UPCOMING -> stringResource(R.string.library_archive_upcoming)
                                ArchiveBookmarkTime.ON_AIR -> stringResource(R.string.library_archive_on_air)
                                ArchiveBookmarkTime.FINISHED -> null
                            }
                            val endTime = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.key.endMs))
                            val metadata = listOfNotNull(stringResource(R.string.library_archive),
                                item.channelTitle, "$date – $endTime", status, progress).joinToString(" · ")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingRow(item.title.ifBlank { stringResource(R.string.ui_unknown_title) },
                                    {
                                        if (ArchiveHistoryPolicy.bookmarkTime(item.key, System.currentTimeMillis()) ==
                                            ArchiveBookmarkTime.FINISHED) vm.playArchive(item, row.progress, onPlayback)
                                        else archiveNow = System.currentTimeMillis()
                                    }, Modifier.weight(1f)
                                        .then(if (favorite && row.key == rows.firstOrNull()?.key) Modifier.focusRequester(first) else Modifier)
                                        .focusRequester(node).returnFocus()
                                        .openMenuOnLeft { if (favorite) drawer?.groups() else drawer?.main() },
                                    value = metadata, symbol = if (status == null) "▶" else "◷")
                                if (!favorite) CompactAction(if (item.key in favoriteArchiveKeys) "★" else "☆",
                                    stringResource(if (item.key in favoriteArchiveKeys) R.string.ui_remove_favorite else R.string.ui_add_favorite),
                                    { vm.toggleArchiveFavorite(item.key) })
                                CompactAction("×", stringResource(R.string.ui_remove), { vm.removeArchive(item.key, favorite) })
                            }
                        } else {
                        val entry = (row as LibraryDisplayRow.Regular).entry
                        val node = remember(entry.item.key) { FocusRequester() }
                        val canPlay = entry.item.key.kind in setOf(MediaKind.LIVE, MediaKind.MOVIE, MediaKind.EPISODE)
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
                            else if (entry.item.key.kind == MediaKind.SERIES) vm.openSeries(entry)
                            else context = ContextTarget(entry, node)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingRow(title, ::open, Modifier.weight(1f)
                                .then(if (favorite && row.key == rows.firstOrNull()?.key) Modifier.focusRequester(first) else Modifier)
                                .focusRequester(node).returnFocus()
                                .openMenuOnLeft { if (favorite) drawer?.groups() else drawer?.main() }
                                .contextPress(::open) { context = ContextTarget(entry, node) },
                                value = metadata, symbol = if (canPlay) "▶" else "›", channelTitle = canPlay)
                            CompactAction("×", stringResource(R.string.ui_remove), { vm.remove(entry.item.key, favorite) })
                        }
                        }
                    }
                }
                val target = context
                val entry = target?.item?.let { saved -> all.firstOrNull { it.item.key == saved.item.key } }
                ItemContextPanel(entry?.item?.title, target?.focus, if (entry == null) emptyList() else buildList {
                    if (entry.item.key.kind in setOf(MediaKind.LIVE, MediaKind.MOVIE, MediaKind.EPISODE))
                        add(ContextAction(stringResource(R.string.ui_watch), { vm.play(entry, onPlayback) }, false))
                    if (entry.item.key.kind == MediaKind.SERIES)
                        add(ContextAction(stringResource(R.string.remote_information), { vm.openSeries(entry) }, false))
                    add(ContextAction(stringResource(R.string.ui_remove), { vm.remove(entry.item.key, favorite) }, false))
                }, onClosed = { context = null })
            }
        }
    }
}

internal enum class FavoriteWatchAction { PLAY, EXPAND_SERIES, COLLAPSE_SERIES }

internal fun favoriteWatchAction(kind: MediaKind, expanded: Boolean): FavoriteWatchAction =
    if (kind != MediaKind.SERIES) FavoriteWatchAction.PLAY
    else if (expanded) FavoriteWatchAction.COLLAPSE_SERIES else FavoriteWatchAction.EXPAND_SERIES
