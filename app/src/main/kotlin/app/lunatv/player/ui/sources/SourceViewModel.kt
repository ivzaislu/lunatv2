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
    private val repo = (application as LunaApplication).graph.sources
    val sources = repo.sources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _editing = MutableStateFlow<SourceEdit?>(null)
    val editing = _editing.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<SourceError?>(null)
    val error = _error.asStateFlow()

    private val catalog = (application as LunaApplication).graph.catalog(viewModelScope)
    internal val importProgress = catalog.progress
    internal val catalogSummaries = catalog.summaries.stateIn(viewModelScope,
        SharingStarted.WhileSubscribed(5000), emptyList())
    internal fun importCatalog(source: Source) {
        if (!_busy.value && source.kind in setOf(SourceKind.M3U, SourceKind.XTREAM, SourceKind.STALKER)) checks.start(source, CheckMode.IMPORT) {
            val result = if (source.kind == SourceKind.XTREAM) catalog.importXtream(source.id) else catalog.import(source.id)
            PlaylistCounts(result.entries, result.skipped, result.unsupported, result.partial)
        }
    }

    private val checker = M3uSourceChecker(viewModelScope)
    private val checks = SourceCheckController(viewModelScope, repo::open, checker::check,
        xtreamCheck = { connection -> XtreamApi(connection).validateAccess(); Unit },
        stalkerCheck = { id -> repo.stalkerSession(id).validateAccess(refresh = true) },
        stalkerImport = { id -> catalog.importStalker(id).let { PlaylistCounts(it.entries, it.skipped, it.unsupported, it.partial) } })
    internal val checkStates = checks.states
    internal fun check(source: Source) { if (!_busy.value) checks.start(source) }
    fun cancelCheck() = checks.cancel()

    fun clear() { checks.cancel(); if (!_busy.value) { _editing.value = null; _error.value = null } }
    private fun perform(action: suspend () -> Unit) {
        if (_busy.value) return
        checks.cancel()
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { action() }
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
    }
    fun save(kind: SourceKind, name: String, connection: Connection, live: Boolean,
             movies: Boolean, series: Boolean, onSaved: () -> Unit) = perform {
        val id = _editing.value?.source?.id
        if (id == null) repo.add(name, kind, connection, live, movies, series)
        else { repo.edit(id, kind, name, connection, live, movies, series); checks.invalidate(id) }
        _editing.value = null
        onSaved()
    }
    fun toggle(source: Source) = perform { repo.setEnabled(source.id, !source.enabled); checks.invalidate(source.id) }
    fun delete(source: Source, onDeleted: () -> Unit) = perform { repo.delete(source.id); checks.invalidate(source.id); onDeleted() }
}
