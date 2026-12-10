package app.lunatv.player.ui.sources

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lunatv.core.Connection
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import app.lunatv.core.XtreamApi
import app.lunatv.player.LunaApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class SourceError { INVALID, STORAGE }
class SourceEdit(val source: Source, val connection: Connection) {
    override fun toString() = "SourceEdit(redacted)"
}

class SourceViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as LunaApplication).graph
    private val repo = graph.sources
    private val operations = graph.sourceOperations
    val sources = repo.sources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _editing = MutableStateFlow<SourceEdit?>(null)
    val editing = _editing.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = combine(_busy, operations.mutating, operations.busy, operations.states, operations.updatingAll) { local, shared, active, states, batch ->
        local || shared || (active && !batch && states.values.none { it.phase == CheckPhase.CHECKING })
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _error = MutableStateFlow<SourceError?>(null)
    val error = _error.asStateFlow()

    private val catalog = graph.catalog
    internal val importProgress = catalog.progress
    internal val catalogSummaries = catalog.summaries.stateIn(viewModelScope,
        SharingStarted.WhileSubscribed(5000), emptyList())
    internal val updatingAll = operations.updatingAll
    internal fun updateAll() { if (!_busy.value) operations.updateAll() }
    internal fun importCatalog(source: Source) {
        if (!_busy.value) operations.start(source, CheckMode.IMPORT)
    }
    internal val checkStates = operations.states
    internal fun check(source: Source) { if (!_busy.value) operations.start(source, CheckMode.CHECK) }
    fun cancelCheck() { operations.cancel() }

    // Closing a settings page must not cancel an already requested import.
    fun clear() { if (!_busy.value) { _editing.value = null; _error.value = null } }
    internal fun rename(id: String, name: String, onSaved: () -> Unit) = perform {
        repo.rename(id, name)
        _editing.value = null
        onSaved()
        null
    }
    private fun perform(action: suspend () -> Source?) {
        if (_busy.value || operations.busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { operations.mutate(startAfter = { it }, action = action) }
            catch (e: CancellationException) { throw e }
            catch (_: IllegalArgumentException) { _error.value = SourceError.INVALID }
            catch (_: Exception) { _error.value = SourceError.STORAGE }
            finally { _busy.value = false }
        }
    }

    fun edit(source: Source, onReady: () -> Unit) = perform {
        val (stored, connection) = checkNotNull(repo.open(source.id))
        _editing.value = SourceEdit(stored, connection)
        onReady()
        null
    }
    fun save(kind: SourceKind, name: String, connection: Connection, live: Boolean,
             movies: Boolean, series: Boolean, onSaved: () -> Unit) = perform {
        val id = _editing.value?.source?.id
        val added = if (id == null) repo.add(name, kind, connection, live, movies, series)
        else { repo.edit(id, kind, name, connection, live, movies, series); operations.invalidate(id); null }
        _editing.value = null
        onSaved()
        added
    }

    internal fun setContentEnabled(id: String, kind: app.lunatv.core.MediaKind, enabled: Boolean) = perform {
        repo.setContentEnabled(id, kind, enabled)
        operations.invalidate(id)
        null
    }

    fun toggle(source: Source) = perform { repo.setEnabled(source.id, !source.enabled); operations.invalidate(source.id); null }
    fun delete(source: Source, onDeleted: () -> Unit) = perform { repo.delete(source.id); operations.invalidate(source.id); onDeleted(); null }
}
