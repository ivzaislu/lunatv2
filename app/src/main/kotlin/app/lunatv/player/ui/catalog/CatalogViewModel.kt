package app.lunatv.player.ui.catalog

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lunatv.core.PlaybackKind
import app.lunatv.core.PlaylistListing
import app.lunatv.core.PlaylistRef
import app.lunatv.core.LibraryItem
import app.lunatv.core.LibraryKey
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackInfo
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackRequest
import app.lunatv.player.playback.LiveZap
import app.lunatv.player.playback.LiveQueueVisibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import app.lunatv.core.PlaylistGroupPolicy
import app.lunatv.player.data.PlaylistSort
import java.util.Locale
import kotlinx.coroutines.launch

internal class CatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as LunaApplication).graph
    private val reader = graph.catalogReader
    private var groupPolicies = emptyMap<String, PlaylistGroupPolicy>()
    private val browser = CatalogBrowser(viewModelScope, load = { source ->
        val index = reader.index(source)
        val policy = groupPolicies[source.sourceId] ?: PlaylistGroupPolicy()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { index.withGroups(policy) }
    })
    val state = browser.state
    private var launchJob: Job? = null
    private var preparedQueue: LiveZap? = null
    init {
        viewModelScope.launch {
            combine(reader.sources, graph.settings.playlistSort, graph.settings.playlistGroups) { sources, sort, policies ->
                Triple(sources, sort, policies)
            }.collect { (sources, sort, policies) ->
                val changed = groupPolicies != policies
                groupPolicies = policies
                val ordered = when (sort) {
                    PlaylistSort.NAME -> sources
                    PlaylistSort.NAME_DESC -> sources.sortedByDescending { it.name.lowercase(Locale.ROOT) }
                    // Reader's projection does not include protocol. Type order is
                    // applied to the settings list, not guessed for channel navigation.
                    PlaylistSort.TYPE -> sources
                }
                // Apply the source list and group policy in one transaction on the main owner.
                // The first settings emission must not cancel an index load it just started.
                if (changed || ordered != state.value.sources) preparedQueue = null
                browser.sources(ordered, reloadPolicies = changed)
            }
        }
    }
    fun restore(ref: PlaylistRef) = browser.restore(ref.sourceId, ref.stableId)
    fun activate() = browser.activate()
    fun cancelLaunch() { launchJob?.cancel() }
    fun deactivate() { launchJob?.cancel(); preparedQueue = null; browser.deactivate() }
    fun source(id: String?) { launchJob?.cancel(); preparedQueue = null; browser.source(id) }
    fun group(id: String?) { launchJob?.cancel(); preparedQueue = null; browser.group(id) }
    fun query(value: app.lunatv.core.CatalogQuery) { launchJob?.cancel(); preparedQueue = null; browser.query(value) }
    fun page(page: Int) { launchJob?.cancel(); browser.page(page) }
    fun refresh() { launchJob?.cancel(); preparedQueue = null; browser.refresh() }
    fun focus(id: String) = browser.focus(id)
    fun focus(ref: PlaylistRef) = browser.focus(ref)
    suspend fun logo(ref: PlaylistRef): android.graphics.Bitmap? {
        val url = reader.logo(ref) ?: return null
        return graph.artwork.load("live:${ref.sourceId}:${ref.generation}", listOf(url), 128, channelLogo = true)
    }
    suspend fun prepare(row: PlaylistListing): PlaybackLaunch? {
        val preferences = graph.settings.playback.first()
        val snapshot = state.value
        val source = snapshot.sources.firstOrNull { it.sourceId == row.ref.sourceId } ?: return null
        val rows = snapshot.allRows
        val index = browser.positionOf(row.ref)
        if (index < 0 || rows.getOrNull(index)?.ref !== row.ref) return null
        val sourceIndex = browser.sourceIndex(row.ref.sourceId, row.ref.generation) ?: return null
        val all = sourceIndex.snapshotRows()
        val visibility = LiveQueueVisibility(snapshot.sources.filter { snapshot.sourceId == null || it.sourceId == snapshot.sourceId },
            emptyMap(), snapshot.query).updated(groupPolicies)
        val queue = preparedQueue?.takeIf { it.rows === rows && it.sourceRows === all &&
            it.groups === snapshot.groups && it.groupId == snapshot.groupId } ?: run {
            // Validate a new immutable navigation snapshot off the UI thread.
            val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                LiveZap(rows, source.name, reader::resolve,
                    groups = snapshot.groups, sourceRows = all, groupId = snapshot.groupId,
                    sourceNames = snapshot.sources.associate { it.sourceId to it.name },
                    onRefSelected = browser::playbackFocus, sourceIndex = sourceIndex, visibility = visibility)
            }
            val latest = state.value
            if (latest.allRows !== rows || latest.groups !== snapshot.groups ||
                latest.sources != snapshot.sources || latest.groupId != snapshot.groupId ||
                visibility.updated(groupPolicies) != visibility ||
                browser.sourceIndex(row.ref.sourceId, row.ref.generation) !== sourceIndex) return null
            preparedQueue = prepared
            prepared
        }
        return queue.launch(index, preferences)
    }
    fun play(row: PlaylistListing, launch: (PlaybackLaunch) -> Unit) {
        val position = browser.positionOf(row.ref)
        if (state.value.allRows.getOrNull(position)?.ref !== row.ref) return
        launchJob?.cancel()
        launchJob = viewModelScope.launch {
            try { prepare(row)?.let(launch) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { browser.failed() }
        }
    }
}
