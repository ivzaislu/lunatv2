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
    fun source(id: String) { launchJob?.cancel(); browser.source(id) }
    fun group(id: String?) { launchJob?.cancel(); browser.group(id) }
    fun query(value: app.lunatv.core.CatalogQuery) { launchJob?.cancel(); browser.query(value) }
    fun page(page: Int) { launchJob?.cancel(); browser.page(page) }
    fun refresh() { launchJob?.cancel(); browser.refresh() }
    fun focus(id: String) = browser.focus(id)
    suspend fun logo(ref: PlaylistRef): android.graphics.Bitmap? {
        val url = reader.logo(ref) ?: return null
        return graph.artwork.load("live:${ref.sourceId}:${ref.generation}", listOf(url), 128)
    }
    fun play(row: PlaylistListing, launch: (PlaybackLaunch) -> Unit) {
        if (state.value.allRows.none { it.ref === row.ref }) return
        launchJob?.cancel()
        launchJob = viewModelScope.launch {
            try {
                val source = state.value.sources.firstOrNull { it.sourceId == row.ref.sourceId } ?: return@launch
                val preferences = graph.settings.playback.first()
                val rows = state.value.allRows
                val index = rows.indexOfFirst { it.ref === row.ref }
                if (index < 0) return@launch
                val start = (index - 25).coerceAtLeast(0)
                val queue = rows.subList(start, minOf(rows.size, start + 50)).toList()
                LiveZap(queue, source.name, reader::resolve, browser::focus).launch(index - start, preferences)?.let(launch)
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { browser.failed() }
        }
    }
}
