package app.lunatv.player.ui.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.data.LibraryEntry
import app.lunatv.player.data.movieRepository
import app.lunatv.player.data.seriesRepository
import app.lunatv.player.data.ArchiveHistoryEntry
import app.lunatv.player.playback.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as LunaApplication).graph
    private val library = graph.library
    private val reader = graph.catalogReader
    val entries = library.entries
    val snapshots = library.snapshots
    private val mutableError = MutableStateFlow(false)
    val error = mutableError.asStateFlow()
    private var playJob: Job? = null
    private var mutation: Job? = null
    fun toggle(item: LibraryItem) = mutate { library.toggle(item) }
    fun remove(key: LibraryKey, favorite: Boolean) = mutate { library.remove(key, favorite) }
    fun clearHistory() = mutate { library.clearHistory() }
    fun removeArchive(key: ArchiveHistoryKey) = mutate { library.removeArchive(key) }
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

    fun playArchive(entry: ArchiveHistoryEntry, launch: (PlaybackLaunch) -> Unit) {
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val key = entry.item.key
                val source = reader.sources.first().firstOrNull { it.sourceId == key.channel.sourceId }
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val index = reader.index(source)
                val rows = index.filtered(null, CatalogQuery())
                val position = rows.indexOfFirst { it.ref.stableId == key.channel.mediaId }
                if (position < 0) throw ProviderException(ProviderFailure.UNSUPPORTED)
                // Do not store provider recording IDs (which may be signed URLs) in history.
                // Re-read the exact original programme from the current published EPG.
                val original = entry.item.programme()
                val programme = graph.guideRepository(listOf(rows[position]))
                    .cachedSchedules(listOf(key.channel), GuideWindow(key.startMs, key.startMs + 1L))
                    ?.firstOrNull()?.programmes?.firstOrNull {
                        it.id == key.programmeId && it.startMs == key.startMs && it.endMs == key.endMs
                    } ?: original
                val capability = reader.resolveArchiveSegment(rows[position].ref, programme, 0L)
                val preferences = graph.settings.playback.first()
                val queue = LiveZap(rows, source.name, reader::resolve, groups = index.groups)
                val next = queue.archiveLaunch(position, programme, preferences,
                    segmentResolver = { ref, item, offset -> reader.resolveArchiveSegment(ref, item, offset) },
                    resumeMs = entry.progress.resumeMs, serverResume = capability.serverSeek, serverSeekStepMs = capability.serverSeekStepMs) { ref, item ->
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
                    val repository: PlayableVodRepository = if (episodes) seriesRepository(source, graph.sources)
                        else movieRepository(source, graph.sources, entry.item.title)
                    val vod = VodKey(key.sourceId, key.kind, key.mediaId)
                    val item = repository.details(vod)
                    val prefs = graph.settings.playback.first()
                    val playback = if (episodes) SeriesPlaybackQueue(repository, source.name)
                        .launch(item, prefs, entry.progress.resumeMs)
                    else PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, entry.progress.resumeMs) {
                        repository.resolve(vod)
                    }, prefs, PlaybackInfo(item.title, source.name), LibraryItem(key, item.title))
                    launch(playback)
                    mutableError.value = false
                    return@launch
                }
                if (key.kind != MediaKind.LIVE) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val source = reader.sources.first().firstOrNull { it.sourceId == key.sourceId }
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val index = reader.index(source)
                val rows = index.filtered(null, CatalogQuery())
                val position = rows.indexOfFirst { it.ref.stableId == key.mediaId }
                if (position < 0) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val preferences = graph.settings.playback.first()
                LiveZap(rows, source.name, reader::resolve, groups = index.groups).launch(position, preferences)?.let(launch)
                mutableError.value = false
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { mutableError.value = true }
        }
    }
}
