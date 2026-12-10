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
    val allRows: List<PlaylistListing> = emptyList(),
    val page: Int = 0,
    val pages: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val focusedId: String? = null,
    val query: CatalogQuery = CatalogQuery(),
    val resultCount: Int = 0,
    val filtering: Boolean = false,
    val sourcesLoaded: Boolean = false
)

/** Main-thread owner. Late loads cannot overwrite a newer source/generation or a closed screen. */
internal class CatalogBrowser(
    private val scope: CoroutineScope,
    private val filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val load: suspend (CatalogSource) -> PlaylistIndex
) {
    private val mutable = MutableStateFlow(CatalogBrowseState())
    val state = mutable.asStateFlow()
    private var index: PlaylistIndex? = null
    private var job: Job? = null
    private var epoch = 0L
    private var active = false
    private var filterJob: Job? = null
    private var filterEpoch = 0L
    private var filtered: List<PlaylistListing>? = null

    private fun invalidateFilter() {
        filterEpoch++; filterJob?.cancel(); filterJob = null; filtered = null
    }

    fun activate() {
        active = true
        if (index == null && !mutable.value.loading) refresh()
        else if (filtered == null) rebuild(mutable.value.page, preserveFocus = true)
    }
    fun deactivate() {
        active = false; epoch++; job?.cancel(); job = null
        if (mutable.value.filtering) invalidateFilter()
        mutable.value = mutable.value.copy(loading = false, filtering = false)
    }
    private var allSelected = false
    private fun selectedSources(state: CatalogBrowseState): List<CatalogSource> =
        if (allSelected) state.sources else state.sources.filter { it.sourceId == state.sourceId }

    fun sources(sources: List<CatalogSource>, reloadPolicies: Boolean = false) {
        val old = mutable.value
        val before = selectedSources(old)
        val selected = if (allSelected) null else sources.firstOrNull { it.sourceId == old.sourceId } ?: sources.firstOrNull()
        mutable.value = old.copy(sources = sources, sourceId = selected?.sourceId, sourcesLoaded = true)
        if (sources.isEmpty()) {
            epoch++; job?.cancel(); index = null; invalidateFilter()
            mutable.value = CatalogBrowseState(sources = sources, sourcesLoaded = true)
        } else if (before != selectedSources(mutable.value)) {
            if (selected?.sourceId != old.sourceId)
                mutable.value = mutable.value.copy(groupId = null, focusedId = null, page = 0, query = CatalogQuery())
            refresh()
        } else if (reloadPolicies) {
            refresh()
        }
    }
    /** Seed the source and focus even before Room emits its first source list. */
    fun restore(sourceId: String, stableId: String) {
        val old = mutable.value
        if (old.sourcesLoaded && old.sources.none { it.sourceId == sourceId }) return
        allSelected = false
        mutable.value = old.copy(sourceId = sourceId, groupId = null, query = CatalogQuery(),
            page = 0, focusedId = stableId)
        refresh()
    }
    fun source(id: String?) {
        if (id == null && allSelected || id != null && id == mutable.value.sourceId) return
        if (id != null && mutable.value.sources.none { it.sourceId == id }) return
        allSelected = id == null
        mutable.value = mutable.value.copy(sourceId = id, groupId = null, page = 0, focusedId = null, query = CatalogQuery())
        refresh()
    }
    fun refresh() {
        epoch++; job?.cancel(); index = null; invalidateFilter()
        val sources = selectedSources(mutable.value)
        if (sources.isEmpty()) return
        val aggregate = allSelected
        val ticket = epoch
        mutable.value = mutable.value.copy(rows = emptyList(), allRows = emptyList(), groups = emptyList(), loading = active, failed = false, filtering = false, resultCount = 0, pages = 0)
        if (!active) return
        job = scope.launch {
            try {
                val result = if (aggregate) {
                    require(sources.sumOf { it.entries.toLong() } <= 100_000L)
                    val parts = sources.map { load(it) }
                    val context = currentCoroutineContext()
                    withContext(filterDispatcher) { PlaylistIndex.combine(parts) { context.ensureActive() } }
                } else load(sources.single())
                ensureActive()
                if (epoch != ticket || !active) return@launch
                index = result
                val old = mutable.value
                val group = old.groupId?.takeIf { id -> result.groups.any { it.id == id } }
                mutable.value = old.copy(groups = result.groups, loading = false, failed = false, groupId = group, revision = result.generation)
                rebuild(old.page, preserveFocus = true)
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) {
                if (epoch == ticket && active)
                    mutable.value = mutable.value.copy(rows = emptyList(), allRows = emptyList(), groups = emptyList(), loading = false, failed = true)
            }
        }
    }
    private fun rebuild(requested: Int, preserveFocus: Boolean = false) {
        val current = index ?: return
        invalidateFilter()
        val snapshot = mutable.value
        val ticket = filterEpoch
        // Default source order is a cheap immutable list lookup; search/sort goes off the main thread.
        if (snapshot.query == CatalogQuery()) {
            filtered = current.filtered(snapshot.groupId, snapshot.query)
            val page = if (preserveFocus) snapshot.focusedId?.let { current.pageOf(snapshot.groupId, it) } ?: requested else requested
            render(page)
            return
        }
        mutable.value = snapshot.copy(rows = emptyList(), allRows = emptyList(), filtering = true, resultCount = 0, pages = 0)
        if (!active) return
        filterJob = scope.launch {
            val rows = withContext(filterDispatcher) { current.filtered(snapshot.groupId, snapshot.query) }
            ensureActive()
            if (!active || ticket != filterEpoch || current !== index) return@launch
            filtered = rows
            val focusPage = if (preserveFocus) snapshot.focusedId?.let { id ->
                rows.indexOfFirst { it.ref.stableId == id }.takeIf { it >= 0 }?.div(50)
            } else null
            render(focusPage ?: requested)
        }
    }
    private fun render(requested: Int) {
        val current = filtered ?: return
        val old = mutable.value
        val pages = (current.size + 49) / 50
        val page = requested.coerceIn(0, (pages - 1).coerceAtLeast(0))
        val start = page * 50
        val rows = current.subList(start, minOf(current.size, start + 50)).toList()
        mutable.value = old.copy(rows = rows, allRows = current, page = page, pages = pages, filtering = false, resultCount = current.size,
            focusedId = old.focusedId?.takeIf { id -> rows.any { it.ref.stableId == id } })
    }
    fun group(id: String?) {
        if (id != null && mutable.value.groups.none { it.id == id }) return
        mutable.value = mutable.value.copy(groupId = id, focusedId = null, page = 0)
        rebuild(0)
    }
    fun query(value: CatalogQuery) {
        if (value == mutable.value.query) return
        mutable.value = mutable.value.copy(query = value, focusedId = null, page = 0)
        rebuild(0)
    }
    fun page(page: Int) {
        if (page !in 0 until mutable.value.pages) return
        mutable.value = mutable.value.copy(focusedId = null)
        render(page)
    }
    fun focus(id: String) {
        val current = mutable.value
        if (current.rows.any { it.ref.stableId == id }) {
            mutable.value = current.copy(focusedId = id)
        } else {
            val position = filtered?.indexOfFirst { it.ref.stableId == id } ?: -1
            if (position >= 0) {
                mutable.value = current.copy(focusedId = id)
                render(position / 50)
            }
        }
    }
    fun sourceIndex(sourceId: String, generation: String): PlaylistIndex? =
        index?.takeIf { selectedSources(mutable.value).any { source ->
            source.sourceId == sourceId && source.generation == generation
        } }
    fun sourceRows(sourceId: String, generation: String): List<PlaylistListing>? =
        sourceIndex(sourceId, generation)?.snapshotRows()

    fun positionOf(ref: PlaylistRef): Int {
        val current = index ?: return -1
        val rows = filtered ?: return -1
        val state = mutable.value
        return if (state.query == CatalogQuery()) current.positionOf(ref, state.groupId)
        else rows.indexOfFirst { it.ref === ref }
    }

    fun focus(ref: PlaylistRef) {
        val position = positionOf(ref)
        if (position < 0) return
        val state = mutable.value
        mutable.value = state.copy(focusedId = ref.stableId)
        if (position / 50 != state.page) render(position / 50)
    }

    /** Called by a fullscreen queue even when the catalog is not composed. */
    fun playbackFocus(sourceId: String, generation: String, id: String) {
        val row = sourceIndex(sourceId, generation)?.find(id)
            ?.takeIf { it.ref.sourceId == sourceId && it.ref.generation == generation } ?: return
        playbackFocus(row.ref)
    }
    fun playbackFocus(ref: PlaylistRef) {
        val current = sourceIndex(ref.sourceId, ref.generation) ?: return
        val position = current.positionOf(ref)
        val row = current.rowAt(position) ?: return
        if (positionOf(row.ref) >= 0) { focus(row.ref); return }
        mutable.value = mutable.value.copy(groupId = row.groupId.takeIf { group -> current.groups.any { it.id == group } },
            query = CatalogQuery(), focusedId = ref.stableId, page = 0)
        rebuild(current.positionOf(row.ref, row.groupId).coerceAtLeast(0) / 50)
        focus(row.ref)
    }
    fun failed() { mutable.value = mutable.value.copy(failed = true) }
}
