package app.lunatv.player.ui.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.data.LibraryEntry
import app.lunatv.player.data.MovieSource
import app.lunatv.player.ui.vod.VodEpisodePosition
import kotlinx.coroutines.ensureActive
import app.lunatv.player.data.movieRepository
import app.lunatv.player.data.seriesRepository
import app.lunatv.player.data.ArchiveHistoryEntry
import app.lunatv.player.playback.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class LibrarySeriesRoute(val source: MovieSource, val key: VodKey,
                                  val repository: PlayableVodRepository) {
    override fun toString() = "LibrarySeriesRoute(redacted)"
}

internal class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as LunaApplication).graph
    private val library = graph.library
    private val reader = graph.catalogReader
    val entries = library.entries
    // Keep saved favorites/history intact; hidden live channels should not be
    // displayed as selectable rows until explicitly restored in settings.
    val snapshots = library.snapshots.combine(graph.settings.playlistGroups) { snapshot, policies ->
        fun visible(key: LibraryKey) = key.kind != MediaKind.LIVE ||
            policies[key.sourceId]?.channelVisible(key.mediaId) != false
        snapshot.copy(entries = snapshot.entries.filter { visible(it.item.key) },
            archives = snapshot.archives.filter {
                val channel = it.item.key.channel
                policies[channel.sourceId]?.channelVisible(channel.mediaId) != false
            }, archiveFavorites = snapshot.archiveFavorites.filter {
                val channel = it.item.key.channel
                policies[channel.sourceId]?.channelVisible(channel.mediaId) != false
            })
    }
    val sourceKinds = graph.sources.sources.map { sources -> sources.associate { it.id to it.kind } }.distinctUntilChanged()
    private val mutableError = MutableStateFlow(false)
    val error = mutableError.asStateFlow()
    private val mutableSeries = MutableStateFlow<LibrarySeriesRoute?>(null)
    val series = mutableSeries.asStateFlow()
    private val mutablePosition = MutableStateFlow<VodEpisodePosition?>(null)
    val position = mutablePosition.asStateFlow()
    val seriesSources = graph.sources.seriesSources

    fun closeSeries() {
        playJob?.cancel()
        mutableSeries.value = null
        mutablePosition.value = null
    }

    fun openSeries(entry: LibraryEntry) {
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val key = entry.item.key
                require(key.kind == MediaKind.SERIES)
                val source = seriesSources.first().firstOrNull { it.id == key.sourceId }
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val vod = VodKey(key.sourceId, key.kind, key.mediaId)
                val saved = VodItem(vod, entry.item.lookupTitle ?: entry.item.title, categoryId = entry.item.lookupCategoryId)
                graph.sources.checkSeriesSource(source)
                coroutineContext.ensureActive()
                mutablePosition.value = null
                mutableSeries.value = LibrarySeriesRoute(source, vod, seriesRepository(source, graph.sources, saved))
                mutableError.value = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableError.value = true }
        }
    }

    fun selectPosition(route: LibrarySeriesRoute, position: VodEpisodePosition) {
        if (mutableSeries.value === route && position.series == route.key) mutablePosition.value = position
    }

    fun playSeriesEpisode(route: LibrarySeriesRoute, key: VodKey, launch: (PlaybackLaunch) -> Unit) {
        if (mutableSeries.value !== route) return
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                require(key.kind == MediaKind.EPISODE && key.sourceId == route.key.sourceId)
                val item = VodPagePolicy.details(key, route.repository.details(key))
                require(item.parentSeriesId == route.key.mediaId)
                val season = requireNotNull(item.season)
                val previous = library.entries.first().firstOrNull { it.item.key == LibraryKey.vod(key) }
                val prefs = graph.settings.playback.first()
                graph.sources.checkSeriesSource(route.source)
                coroutineContext.ensureActive()
                if (mutableSeries.value !== route) return@launch
                selectPosition(route, VodEpisodePosition(route.key, season, key))
                val queue = SeriesPlaybackQueue(route.repository, route.source.name) { episode ->
                    if (episode.parentSeriesId == route.key.mediaId && episode.season != null)
                        selectPosition(route, VodEpisodePosition(route.key, requireNotNull(episode.season), episode.key))
                }
                launch(queue.launch(item, prefs, previous?.progress?.resumeMs ?: 0L))
                mutableError.value = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableError.value = true }
        }
    }

    private var playJob: Job? = null
    private var mutation: Job? = null
    fun toggle(item: LibraryItem) = mutate { library.toggle(item) }
    fun remove(key: LibraryKey, favorite: Boolean) = mutate { library.remove(key, favorite) }
    fun clearHistory() = mutate { library.clearHistory() }
    fun removeArchive(key: ArchiveHistoryKey, favorite: Boolean = false) = mutate { library.removeArchive(key, favorite) }
    fun toggleArchiveFavorite(key: ArchiveHistoryKey) = mutate { library.toggleArchiveFavorite(key) }
    fun toggleArchiveFavorite(item: ArchiveHistoryItem) = mutate { library.toggleArchiveFavorite(item) }
    fun dismissError() { mutableError.value = false }
    private fun mutate(action: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = viewModelScope.launch {
            try { action(); mutableError.value = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableError.value = true }
        }
    }
    fun cancelLaunch() { playJob?.cancel() }

    fun playArchive(item: ArchiveHistoryItem, progress: WatchProgress, launch: (PlaybackLaunch) -> Unit) {
        if (ArchiveHistoryPolicy.bookmarkTime(item.key, System.currentTimeMillis()) != ArchiveBookmarkTime.FINISHED) return
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val key = item.key
                val source = reader.sources.first().firstOrNull { it.sourceId == key.channel.sourceId }
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val visibility = LiveQueueVisibility(listOf(source), emptyMap(), useGroups = false)
                    .updated(graph.settings.playlistGroups.first())
                val base = reader.index(source)
                val index = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    base.withGroups(visibility.policies.getValue(source.sourceId))
                }
                val rows = index.filtered(null, CatalogQuery())
                val position = rows.indexOfFirst { it.ref.stableId == key.channel.mediaId }
                if (position < 0) throw ProviderException(ProviderFailure.UNSUPPORTED)
                // Do not store provider recording IDs (which may be signed URLs) in history.
                // Re-read the exact original programme from the current published EPG.
                val original = item.programme()
                val programme = graph.guideRepository(listOf(rows[position]))
                    .cachedSchedules(listOf(key.channel), GuideWindow(key.startMs, key.startMs + 1L))
                    ?.firstOrNull()?.programmes?.firstOrNull {
                        it.id == key.programmeId && it.startMs == key.startMs && it.endMs == key.endMs
                    } ?: original
                val capability = reader.resolveArchiveSegment(rows[position].ref, programme, 0L)
                val preferences = graph.settings.playback.first()
                val queue = LiveZap(rows, source.name, reader::resolve, groups = index.groups, sourceIndex = index, visibility = visibility)
                val next = queue.archiveLaunch(position, programme, preferences,
                    segmentResolver = { ref, item, offset -> reader.resolveArchiveSegment(ref, item, offset) },
                    resumeMs = progress.resumeMs, serverResume = capability.serverSeek, serverSeekStepMs = capability.serverSeekStepMs) { ref, item ->
                    reader.resolveArchive(ref, item)
                } ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                launch(next)
                mutableError.value = false
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { mutableError.value = true }
        }
    }
    fun play(entry: LibraryEntry, launch: (PlaybackLaunch) -> Unit) {
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val key = entry.item.key
                if (key.kind == MediaKind.MOVIE || key.kind == MediaKind.EPISODE) {
                    val episodes = key.kind == MediaKind.EPISODE
                    val available = if (episodes) graph.sources.seriesSources else graph.sources.movieSources
                    val source = available.first().firstOrNull { it.id == key.sourceId }
                        ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                    val savedParent = if (episodes && source.kind == SourceKind.VPORTAL.name) {
                        val parent = key.mediaId.substringBefore(':')
                        val hint = entry.item.lookupTitle
                        if (!parent.matches(Regex("[0-9a-f]{64}")) || hint == null)
                            throw ProviderException(ProviderFailure.UNSUPPORTED)
                        VodItem(VodKey(key.sourceId, MediaKind.SERIES, parent), hint,
                            categoryId = entry.item.lookupCategoryId)
                    } else null
                    val repository: PlayableVodRepository = if (episodes) seriesRepository(source, graph.sources, savedParent)
                        else movieRepository(source, graph.sources, entry.item.lookupTitle ?: entry.item.title, entry.item.lookupCategoryId)
                    val vod = VodKey(key.sourceId, key.kind, key.mediaId)
                    val item = repository.details(vod)
                    val prefs = graph.settings.playback.first()
                    val playback = if (episodes) SeriesPlaybackQueue(repository, source.name)
                        .launch(item, prefs, entry.progress.resumeMs)
                    else PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, entry.progress.resumeMs) {
                        repository.resolve(item)
                    }, prefs, PlaybackInfo(item.title, source.name), LibraryItem.vod(item))
                    launch(playback)
                    mutableError.value = false
                    return@launch
                }
                if (key.kind != MediaKind.LIVE) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val source = reader.sources.first().firstOrNull { it.sourceId == key.sourceId }
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val visibility = LiveQueueVisibility(listOf(source), emptyMap(), useGroups = false)
                    .updated(graph.settings.playlistGroups.first())
                val base = reader.index(source)
                val index = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    base.withGroups(visibility.policies.getValue(source.sourceId))
                }
                val rows = index.filtered(null, CatalogQuery())
                val position = rows.indexOfFirst { it.ref.stableId == key.mediaId }
                if (position < 0) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val preferences = graph.settings.playback.first()
                LiveZap(rows, source.name, reader::resolve, groups = index.groups, sourceIndex = index, visibility = visibility).launch(position, preferences)?.let(launch)
                mutableError.value = false
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { mutableError.value = true }
        }
    }
}
