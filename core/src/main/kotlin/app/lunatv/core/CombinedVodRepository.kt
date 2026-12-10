package app.lunatv.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Combined navigation only. Provider identity and playback remain source scoped.
 * Source order is deliberately retained; never pretend to globally sort partial pages. */
class CombinedVodRepository(private val parts: List<PlayableVodRepository>,
                            private val revision: String) : PlayableVodRepository {
    init { require(parts.isNotEmpty() && parts.map { it.sourceId }.distinct().size == parts.size &&
        parts.all { it.sourceIds == setOf(it.sourceId) }) }

    override val sourceId = "vod:all"
    override val sourceIds = parts.mapTo(linkedSetOf()) { it.sourceId }
    val restrictedGroups = parts.any { it is VisibleVodRepository && it.restricted }
    override val supportsSearch = parts.all { it.supportsSearch }
    override val mixedCatalog = parts.all { it.mixedCatalog }
    override suspend fun openCatalogItem(item: VodItem) = part(item.key).openCatalogItem(item)
    override val searchRequiresAll = parts.any { it.searchRequiresAll }
    override val allowDuplicateCatalogPages = parts.any { it.allowDuplicateCatalogPages }
    override val deferSeasonDiscovery = parts.any { it.deferSeasonDiscovery }
    override fun deferSeasonDiscovery(key: VodKey) = part(key).deferSeasonDiscovery(key)
    override val supportsYearFilter = parts.all { it.supportsYearFilter }
    override val supportsTmdb = parts.any { it.supportsTmdb }
    override fun supportsTmdb(key: VodKey): Boolean =
        parts.firstOrNull { it.sourceId == key.sourceId }?.supportsTmdb(key) == true

    private data class Segment(val repository: PlayableVodRepository, val category: String?)
    private data class Groups(val rows: List<VodCategory>, val segments: Map<String, List<Segment>>)
    private val categoryLock = Mutex()
    private val groups = mutableMapOf<MediaKind, Groups>()

    private fun buildGroups(kind: MediaKind, rowsBySource: Map<String, List<VodCategory>>): Groups {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        require(rowsBySource.keys.all { it in sourceIds })
        val names = linkedMapOf<String, MutableList<Segment>>()
        for (part in parts) {
            val rows = rowsBySource[part.sourceId].orEmpty()
            require(rows.size <= 10_000 && rows.map { it.id }.distinct().size == rows.size)
            for (category in rows) names.getOrPut(category.title) { arrayListOf() }
                .add(Segment(part, category.id))
        }
        val categories = names.keys.map { VodCategory(PlaylistIdentity.digest("vod.group.all", kind.name, it), it) }
        return Groups(categories, categories.associate { it.id to names.getValue(it.title).toList() })
    }

    /** Install persisted/fresh category summaries without calling the portal again.
     * Existing page cursors retain their original route, even after refresh. */
    suspend fun replaceCategories(kind: MediaKind, rowsBySource: Map<String, List<VodCategory>>): List<VodCategory> =
        categoryLock.withLock {
            val visible = parts.associate { part ->
                val rows = rowsBySource[part.sourceId].orEmpty()
                part.sourceId to if (part is VisibleVodRepository) part.replaceCategories(rows) else rows
            }
            buildGroups(kind, visible).also { groups[kind] = it }.rows
        }

    private suspend fun groups(kind: MediaKind): Groups = categoryLock.withLock {
        groups[kind] ?: buildGroups(kind, parts.associate { it.sourceId to it.categories(kind) })
            .also { groups[kind] = it }
    }

    private val routeLock = Mutex()
    private val routes = LinkedHashMap<String, List<Segment>>(16, .75f, true)
    private suspend fun route(scope: String, segments: List<Segment>?, cursorRoute: String?): Pair<String, List<Segment>> =
        routeLock.withLock {
            if (cursorRoute != null) {
                val saved = routes[cursorRoute] ?: throw ProviderException(ProviderFailure.INCOMPLETE)
                require(cursorRoute == routeId(scope, saved))
                return@withLock cursorRoute to saved
            }
            val rows = requireNotNull(segments)
            val id = routeId(scope, rows)
            routes[id] = rows
            while (routes.size > 16) routes.remove(routes.keys.first())
            id to rows
        }

    private fun routeId(scope: String, rows: List<Segment>): String = PlaylistIdentity.digest(
        "vod.all.route", scope, *rows.flatMap { listOf(it.repository.sourceId, it.category.orEmpty()) }.toTypedArray())

    override suspend fun categories(kind: MediaKind): List<VodCategory> = groups(kind).rows

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        require(query.order == VodOrder.SOURCE && (query.text.isBlank() || supportsSearch) &&
            (query.year == null || supportsYearFilter))
        val scope = PlaylistIdentity.digest("vod.all.page.v2", revision, kind.name, categoryId.orEmpty(),
            query.text, query.year?.toString().orEmpty())
        val raw = cursor?.opaque?.split(':', limit = 4)
        if (raw != null) require(raw.size == 4 && raw[0] == scope)
        val current = if (raw != null) null else if (categoryId == null) parts.map { Segment(it, null) }
            else groups(kind).segments[categoryId] ?: error("Unknown category")
        val (routeId, segments) = route(scope, current, raw?.get(1))
        var index = raw?.get(2)?.toIntOrNull() ?: if (raw == null) 0 else error("Invalid cursor")
        require(index in segments.indices)
        var inner = raw?.get(3)?.takeIf { it.isNotEmpty() }?.let(::PageCursor)
        while (index < segments.size) {
            val segment = segments[index]
            val page = VodPagePolicy.catalog(segment.repository.sourceId, kind,
                segment.repository.queryPage(kind, segment.category, query, inner), segment.repository.mixedCatalog)
            require(page.next?.opaque != "" && (page.next == null || page.next.opaque != inner?.opaque))
            val nextIndex = if (page.next != null) index else index + 1
            val next = if (nextIndex < segments.size)
                PageCursor("$scope:$routeId:$nextIndex:${page.next?.opaque.orEmpty()}") else null
            if (page.items.isNotEmpty()) return VodPage(page.items, next)
            // Empty terminal pages are skipped. Empty nonterminal pages are invalid.
            require(page.next == null)
            index++
            inner = null
        }
        return VodPage(emptyList())
    }

    private fun part(key: VodKey): PlayableVodRepository =
        parts.firstOrNull { it.sourceId == key.sourceId } ?: throw ProviderException(ProviderFailure.UNSUPPORTED)

    override suspend fun details(key: VodKey) = VodPagePolicy.details(key, part(key).details(key))
    override suspend fun details(item: VodItem) = VodPagePolicy.details(item.key, part(item.key).details(item))
    override suspend fun seasons(series: VodKey) = part(series).seasons(series)
    override suspend fun seasons(series: VodItem) = part(series.key).seasons(series)
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?) =
        VodPagePolicy.episodes(series, season, part(series).episodes(series, season, cursor))
    override suspend fun resolve(key: VodKey) = part(key).resolve(key)
    override suspend fun resolve(item: VodItem) = part(item.key).resolve(item)
}
