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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal class CatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as LunaApplication).graph
    private val reader = graph.catalogReader
    private val browser = CatalogBrowser(viewModelScope, load = reader::index)
    val state = browser.state
    private var launchJob: Job? = null
    init { viewModelScope.launch { reader.sources.collect { browser.sources(it) } } }
    fun activate() = browser.activate()
    fun cancelLaunch() { launchJob?.cancel() }
    fun deactivate() { launchJob?.cancel(); browser.deactivate() }
    fun source(id: String?) { launchJob?.cancel(); browser.source(id) }
    fun group(id: String?) { launchJob?.cancel(); browser.group(id) }
    fun query(value: app.lunatv.core.CatalogQuery) { launchJob?.cancel(); browser.query(value) }
    fun page(page: Int) { launchJob?.cancel(); browser.page(page) }
    fun refresh() { launchJob?.cancel(); browser.refresh() }
    fun focus(id: String) = browser.focus(id)
    suspend fun logo(ref: PlaylistRef): android.graphics.Bitmap? {
        val url = reader.logo(ref) ?: return null
        return graph.artwork.load("live:${ref.sourceId}:${ref.generation}", listOf(url), 128)
    }
    suspend fun prepare(row: PlaylistListing): PlaybackLaunch? {
        val preferences = graph.settings.playback.first()
        val snapshot = state.value
        val source = snapshot.sources.firstOrNull { it.sourceId == row.ref.sourceId } ?: return null
        val rows = snapshot.allRows
        val index = rows.indexOfFirst { it.ref === row.ref }
        if (index < 0) return null
        val all = browser.sourceRows(row.ref.sourceId, row.ref.generation) ?: return null
        return LiveZap(rows, source.name, reader::resolve,
            groups = snapshot.groups, sourceRows = all, groupId = snapshot.groupId,
            sourceNames = snapshot.sources.associate { it.sourceId to it.name },
            onRefSelected = { ref -> browser.playbackFocus(ref.sourceId, ref.generation, ref.stableId) }).launch(index, preferences)
    }
    fun play(row: PlaylistListing, launch: (PlaybackLaunch) -> Unit) {
        if (state.value.allRows.none { it.ref === row.ref }) return
        launchJob?.cancel()
        launchJob = viewModelScope.launch {
            try { prepare(row)?.let(launch) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { browser.failed() }
        }
    }
}
