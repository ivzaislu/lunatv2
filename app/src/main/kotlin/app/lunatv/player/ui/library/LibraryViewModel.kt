package app.lunatv.player.ui.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.data.LibraryEntry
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
    private val mutableError = MutableStateFlow(false)
    val error = mutableError.asStateFlow()
    private var playJob: Job? = null
    private var mutation: Job? = null
    fun toggle(item: LibraryItem) = mutate { library.toggle(item) }
    fun remove(key: LibraryKey, favorite: Boolean) = mutate { library.remove(key, favorite) }
    fun clearHistory() = mutate { library.clearHistory() }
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
    fun play(entry: LibraryEntry, launch: (PlaybackLaunch) -> Unit) {
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val key = entry.item.key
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
