package app.lunatv.player.ui.catalog

import app.lunatv.core.*
import app.lunatv.player.data.CatalogSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CatalogBrowseState(
    val sources: List<CatalogSource> = emptyList(),
    val sourceId: String? = null,
    val revision: String? = null,
    val groups: List<PlaylistGroup> = emptyList(),
    val groupId: String? = null,
    val rows: List<PlaylistListing> = emptyList(),
    val page: Int = 0,
    val pages: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val focusedId: String? = null
)

/** Main-thread owner. Late loads cannot overwrite a newer source/generation or a closed screen. */
internal class CatalogBrowser(
    private val scope: CoroutineScope,
    private val load: suspend (CatalogSource) -> PlaylistIndex
) {
    private val mutable = MutableStateFlow(CatalogBrowseState())
    val state = mutable.asStateFlow()
    private var index: PlaylistIndex? = null
    private var job: Job? = null
    private var epoch = 0L
    private var active = false

    fun activate() { active = true; if (index == null && !mutable.value.loading) refresh() }
    fun deactivate() {
        active = false; epoch++; job?.cancel(); job = null
        mutable.value = mutable.value.copy(loading = false)
    }
    fun sources(sources: List<CatalogSource>) {
        val old = mutable.value
        val selected = sources.firstOrNull { it.sourceId == old.sourceId } ?: sources.firstOrNull()
        val previous = old.sources.firstOrNull { it.sourceId == old.sourceId }
        mutable.value = old.copy(sources = sources)
        if (selected == null) {
            epoch++; job?.cancel(); index = null
            mutable.value = CatalogBrowseState(sources = sources)
        } else if (previous == null || selected.sourceId != previous.sourceId || selected.generation != previous.generation ||
            selected.entries != previous.entries) {
            if (selected.sourceId != old.sourceId)
                mutable.value = mutable.value.copy(groupId = null, focusedId = null, page = 0)
            mutable.value = mutable.value.copy(sourceId = selected.sourceId)
            refresh()
        }
    }
    fun source(id: String) {
        if (id == mutable.value.sourceId || mutable.value.sources.none { it.sourceId == id }) return
        mutable.value = mutable.value.copy(sourceId = id, groupId = null, page = 0, focusedId = null)
        refresh()
    }
    fun refresh() {
        epoch++; job?.cancel(); index = null
        val source = mutable.value.sources.firstOrNull { it.sourceId == mutable.value.sourceId } ?: return
        val ticket = epoch
        mutable.value = mutable.value.copy(rows = emptyList(), groups = emptyList(), loading = active, failed = false)
        if (!active) return
        job = scope.launch {
            try {
                val result = load(source)
                ensureActive()
                if (epoch != ticket || !active) return@launch
                index = result
                val old = mutable.value
                val group = old.groupId?.takeIf { id -> result.groups.any { it.id == id } }
                val page = old.focusedId?.let { result.pageOf(group, it) } ?: old.page
                mutable.value = old.copy(groups = result.groups, loading = false, failed = false, groupId = group, revision = result.generation)
                render(page)
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) {
                if (epoch == ticket && active)
                    mutable.value = mutable.value.copy(rows = emptyList(), groups = emptyList(), loading = false, failed = true)
            }
        }
    }
    private fun render(requested: Int) {
        val current = index ?: return
        val old = mutable.value
        val pages = (current.count(old.groupId) + 49) / 50
        val page = requested.coerceIn(0, (pages - 1).coerceAtLeast(0))
        val rows = current.page(old.groupId, page)
        mutable.value = old.copy(rows = rows, page = page, pages = pages,
            focusedId = old.focusedId?.takeIf { id -> rows.any { it.ref.stableId == id } })
    }
    fun group(id: String?) {
        if (id != null && mutable.value.groups.none { it.id == id }) return
        mutable.value = mutable.value.copy(groupId = id, focusedId = null)
        render(0)
    }
    fun page(page: Int) {
        if (page !in 0 until mutable.value.pages) return
        mutable.value = mutable.value.copy(focusedId = null)
        render(page)
    }
    fun focus(id: String) {
        if (mutable.value.rows.any { it.ref.stableId == id })
            mutable.value = mutable.value.copy(focusedId = id)
    }
    fun failed() { mutable.value = mutable.value.copy(failed = true) }
}
