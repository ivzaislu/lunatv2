package app.lunatv.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Own VPortal movie adapter. Category routes only, never a full title index.
 * A page carries its own temporary routing data in RAM; saved library keys
 * contain hashes only. Recovery uses a bounded exact-identity provider search. */
class VPortalMovieRepository(
    override val sourceId: String,
    private val revision: String,
    private val session: suspend () -> VPortalApi,
    private val validate: suspend () -> Unit = {},
    private val titleHint: String? = null,
    private val catalogKind: MediaKind = MediaKind.MOVIE,
    private val categoryHint: String? = null,
    private val mixed: Boolean = false
) : PlayableVodRepository {
    override val mixedCatalog get() = mixed
    override val supportsSearch = true
    override val searchRequiresAll = true
    private val rootLock = Mutex()
    private data class Route(val id: String, val title: String, val json: String, val role: VPortalCategoryRole)
    private var roots: List<Route>? = null

    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)
    private fun incomplete(): Nothing = throw ProviderException(ProviderFailure.INCOMPLETE)
    init { require(catalogKind == MediaKind.MOVIE || catalogKind == MediaKind.SERIES) }
    private fun movie(kind: MediaKind) { if (kind != catalogKind) throw ProviderException(ProviderFailure.UNSUPPORTED) }
    private fun key(key: VodKey) { movie(key.kind); require(key.sourceId == sourceId) }
    private fun JsonObject.text(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
    private fun JsonObject.obj(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun rows(page: JsonObject): List<JsonObject> = page.getAsJsonArray("items").map { it.asJsonObject }
    private fun more(page: JsonObject) = listOf("has_more", "hasMore").any { page.text(it) in setOf("true", "1") }
    private fun count(page: JsonObject): Long? = listOf("count", "total", "total_items", "total_count")
        .filter(page::has).map { page.text(it)?.toLongOrNull()?.takeIf { n -> n in 0..1_000_000_000L } }.distinct().singleOrNull()

    private suspend fun <T> request(block: suspend (VPortalApi) -> T): T {
        val value = block(session())
        currentCoroutineContext().ensureActive()
        validate()
        return value
    }

    private suspend fun roots(api: VPortalApi): List<Route> = rootLock.withLock {
        roots?.let { return@withLock it }
        val root = api.catalogue(JsonObject().apply { addProperty("limit", 100) }, root = true)
        val categories = rows(root).filterNot { it.text("type") in setOf("search", "filter") }
        if (more(root) || categories.size > 100 || categories.any { it.text("type") != "category" }) incomplete()
        val result = categories.map { row ->
            Route(api.identity(row, ""), row.text("title") ?: invalid(),
                api.checkedRoute(row.obj("request") ?: invalid()).apply { addProperty("limit", 50) }.toString(),
                VPortalKinds.role(row.text("title") ?: invalid(), row.obj("request") ?: invalid()))
        }
        if (result.map { it.id }.distinct().size != result.size || result.sumOf { it.json.length + it.title.length } > 128_000) incomplete()
        currentCoroutineContext().ensureActive()
        result.also { roots = it }
    }

    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        movie(kind)
        return request { api -> roots(api).filter { eligible(it.role) }.map { VodCategory(it.id, it.title) } }
    }
    override suspend fun categorySummary(kind: MediaKind): VodCategorySummary {
        movie(kind)
        return request { api ->
            val summary = api.categorySummaries() ?: incomplete()
            if (mixed) summary.combined else if (catalogKind == MediaKind.SERIES) summary.series else summary.movies
        }
    }

    private fun eligible(role: VPortalCategoryRole) = mixed || when (role) {
        VPortalCategoryRole.MOVIES -> catalogKind == MediaKind.MOVIE
        VPortalCategoryRole.SERIES -> catalogKind == MediaKind.SERIES
        else -> true
    }
    private data class Task(val route: String, val category: String?, val depth: Int, val consumed: Long = 0)
    private data class Position(val index: Int, val pending: List<Task>, val steps: Int)
    private fun encode(scope: String, p: Position): PageCursor {
        val data = JsonObject().apply {
            addProperty("index", p.index); addProperty("steps", p.steps)
            add("pending", com.google.gson.JsonArray().apply {
                p.pending.forEach { task -> add(JsonObject().apply {
                    addProperty("route", task.route); addProperty("category", task.category)
                    addProperty("depth", task.depth); addProperty("consumed", task.consumed)
                }) }
            })
        }.toString()
        if (data.length > 65_536) incomplete()
        return PageCursor("$scope:$data")
    }
    private fun decode(scope: String, cursor: PageCursor): Position {
        if (cursor.opaque.length > 66_000 || !cursor.opaque.startsWith("$scope:")) incomplete()
        return try {
            val obj = JsonParser.parseString(cursor.opaque.substringAfter(':')).asJsonObject
            val index = obj.get("index").asInt
            val steps = obj.get("steps").asInt
            val pending = obj.getAsJsonArray("pending").map { value ->
                val row = value.asJsonObject
                Task(row.get("route").asString, row.text("category"), row.get("depth").asInt, row.get("consumed").asLong)
            }
            if (index !in 0..100 || steps !in 0..12_000 || pending.size > 32 ||
                pending.any { it.depth !in 0..8 || it.consumed !in 0..1_000_000L }) incomplete()
            Position(index, pending, steps)
        } catch (_: Exception) { incomplete() }
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage =
        browsePage(kind, categoryId, query, cursor, null)

    private suspend fun browsePage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?,
                                   lookupKey: VodKey?): VodPage {
        val exactLookup = lookupKey != null
        movie(kind)
        if (query.year != null || query.order != VodOrder.SOURCE || (query.text.isNotBlank() && categoryId != null))
            throw ProviderException(ProviderFailure.UNSUPPORTED)
        val search = query.text.trim()
        require(search.length <= 256 && search.none(Char::isISOControl))
        val scope = PlaylistIdentity.digest("vportal.movie.page.v2", sourceId, revision, catalogKind.name, categoryId.orEmpty(), search)
        return request { api ->
            val start = if (search.isNotEmpty()) emptyList() else roots(api).filter {
                (categoryId == null || it.id == categoryId) && (exactLookup || eligible(it.role))
            }
            if (search.isEmpty() && categoryId != null && start.isEmpty()) incomplete()
            val initial = cursor?.let { decode(scope, it) } ?: Position(0,
                if (search.isNotEmpty()) listOf(Task(JsonObject().apply {
                    addProperty("cmd", "search"); addProperty("query", search); addProperty("limit", 50)
                }.toString(), null, 0)) else emptyList(), 0)
            var index = initial.index
            var steps = initial.steps
            val pending = ArrayDeque(initial.pending)
            val seen = HashSet<String>()
            var inspections = 0
            repeat(12) {
                currentCoroutineContext().ensureActive()
                if (pending.isEmpty()) {
                    if (index >= start.size) return@request VodPage(emptyList())
                    val root = start[index++]
                    pending.add(Task(root.json, root.id, 0))
                }
                if (++steps > 12_000) incomplete()
                val task = pending.removeFirst()
                val route = api.parseRoute(task.route)
                if (!seen.add(api.canonicalRoute(route))) incomplete()
                val page = api.catalogue(route)
                val result = rows(page)
                val content = result.filterNot { it.text("type") in setOf("next", "search", "filter") }
                if (content.size > 1000) incomplete() // existing UI page limit
                val next = result.filter { it.text("type") == "next" }
                if (next.size > 1 || task.consumed + content.size > 1_000_000L) incomplete()
                val consumed = task.consumed + content.size
                // Live VPortal search may return only type/items, with no count.
                // A short final page without next is usable; do not invent a total.
                if (next.isEmpty() && (more(page) || count(page)?.let { it > consumed } == true ||
                        search.isNotEmpty() && !exactLookup && count(page) == null &&
                        content.size >= (route.text("limit")?.toIntOrNull() ?: 50) &&
                        listOf("has_more", "hasMore").none { page.text(it) in setOf("false", "0") }))
                    incomplete()
                if (next.isNotEmpty()) {
                    if (content.isEmpty()) incomplete()
                    val following = continuation(api, route, next.single().obj("request") ?: invalid(), content.size)
                    pending.addFirst(Task(following.toString(), task.category, task.depth, consumed))
                }
                val children = content.filter { it.text("type") == "category" }
                if (search.isNotEmpty() && children.isNotEmpty()) incomplete()
                for (child in children.asReversed()) {
                    if (task.depth >= 8) incomplete()
                    val nested = api.checkedRoute(child.obj("request") ?: invalid()).apply { addProperty("limit", 50) }
                    if (api.canonicalRoute(nested) == api.canonicalRoute(route)) incomplete()
                    pending.addFirst(Task(nested.toString(), task.category, task.depth + 1))
                }
                if (pending.size > 32) incomplete()
                if (content.any { it.text("type") !in setOf("category", "stream", "multistream") }) invalid()
                val role = start.firstOrNull { it.id == task.category }?.role ?: VPortalCategoryRole.UNKNOWN
                val items = ArrayList<VodItem>()
                for (row in content) {
                    if (row.text("type") == "category") continue
                    var classified = VPortalKinds.kind(row, if (mixed) VPortalCategoryRole.UNKNOWN else role)
                    val unresolved = mixed && classified == null
                    if (unresolved) {
                        // Retain ambiguous containers without a detail request.
                        classified = MediaKind.MOVIE
                    } else if (exactLookup && classified == null) {
                        // Only accept an exact saved hash; no title-only recovery.
                        classified = catalogKind
                    } else if (classified == null && search.isNotEmpty()) {
                        // Explicit search only, not the poster grid. Bound
                        // ambiguous detail requests; broad queries must narrow.
                        if (++inspections > 8) incomplete()
                        val detail = api.inspectContainer(row.obj("request") ?: invalid())
                        classified = VPortalKinds.detailKind(detail, row.text("title") ?: invalid(), row.obj("request"))
                    } else if (classified == null) {
                        // Unknown unnumbered flick container: do not assert series.
                        classified = MediaKind.MOVIE
                    }
                    if (classified == null || !mixed && classified != catalogKind) continue
                    val entry = item(api, row, page, route, task.category, lookupKey, classified)
                        .copy(needsKindResolution = unresolved)
                    if (lookupKey == null || entry.key == lookupKey) items.add(entry)
                }
                val unique = items.distinctBy { it.key }
                if (items.size != unique.size && items.groupBy { it.key }.values.any { group ->
                        group.size > 1 && group.any { it.providerRoute == null || !isGroupedVPortalSeries(it) } &&
                            !(mixed && group.all { it == group.first() })
                    }) incomplete()
                val remaining = pending.isNotEmpty() || index < start.size
                if (unique.isNotEmpty() || !remaining)
                    return@request VodPagePolicy.catalog(sourceId, kind, VodPage(unique,
                        if (remaining) encode(scope, Position(index, pending.toList(), steps)) else null), mixed)
            }
            incomplete()
        }
    }

    internal fun continuation(api: VPortalApi, current: JsonObject, supplied: JsonObject, count: Int): JsonObject {
        val out = api.checkedRoute(current)
        val next = api.checkedRoute(supplied)
        for ((name, value) in next.entrySet()) {
            if (name !in setOf("offset", "page", "cursor", "limit") && (!current.has(name) || current.get(name) != value)) incomplete()
            out.add(name, value)
        }
        for (name in listOf("offset", "page")) if (next.has(name)) {
            val n = next.text(name)?.toLongOrNull() ?: incomplete()
            if (n <= (current.text(name)?.toLongOrNull() ?: 0L) || n > 999_999_999L) incomplete()
        }
        if (next.has("cursor")) {
            if (next.text("cursor") == null || next.text("cursor") == current.text("cursor")) incomplete()
        } else if (!next.has("offset") && !next.has("page"))
            out.addProperty("offset", (current.text("offset")?.toLongOrNull() ?: 0L) + count)
        out.addProperty("limit", 50)
        if (api.canonicalRoute(out) == api.canonicalRoute(current)) incomplete()
        return out
    }

    private fun item(api: VPortalApi, row: JsonObject, page: JsonObject, route: JsonObject, category: String?,
                     lookupKey: VodKey? = null, itemKind: MediaKind = catalogKind): VodItem {
        val title = row.text("title")?.takeIf { it.length <= 512 } ?: invalid()
        val explicit = row.text("id") ?: row.text("fid")
        val itemRequest = row.obj("request")
        // Exact playback routes distinguish variants. Direct rows with IDs
        // use ID+title, without one remain scoped to their original category.
        val legacySeriesId = if (itemKind == MediaKind.SERIES)
            PlaylistIdentity.digest("vportal.series.request.v1", api.canonicalRoute(itemRequest ?: invalid())) else null
        val numbered = if (itemKind == MediaKind.SERIES && lookupKey?.mediaId != legacySeriesId)
            VPortalKinds.numbered(row) else null
        val id = when {
            numbered != null -> VPortalKinds.groupId(numbered.base)
            legacySeriesId != null -> legacySeriesId
            itemRequest != null -> PlaylistIdentity.digest("vportal.movie.request.v1", api.canonicalRoute(itemRequest))
            explicit != null -> PlaylistIdentity.digest("vportal.movie.direct.v1", explicit, title)
            else -> PlaylistIdentity.digest("vportal.movie.scoped.v1", category.orEmpty(), title, api.canonicalRoute(route))
        }
        val locator = if (itemKind == MediaKind.SERIES) api.canonicalRoute(itemRequest ?: invalid())
            else api.movieLocator(row, route, category.orEmpty()).opaque
        if (locator.length > 16_384) incomplete()
        val metadata = vportalMetadata(api, row, page, itemKind)
        return VodItem(VodKey(sourceId, itemKind, id), numbered?.base ?: title,
            if (numbered != null && numbered.number != 1) metadata.copy(year = null) else metadata,
            categoryId = category, providerRoute = locator, season = numbered?.number)
    }

    /** The provider has not exposed a separate verified descriptive endpoint.
     * Do not turn a focused-card metadata request into a play request. */
    override suspend fun details(item: VodItem): VodItem {
        key(item.key)
        if (item.providerRoute == null) return details(item.key)
        validate()
        return item
    }
    override suspend fun details(key: VodKey): VodItem {
        key(key)
        val hint = titleHint?.takeIf { it.length in 1..256 && it.none(Char::isISOControl) && !it.contains("://") }
        val category = categoryHint?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        // Recovery never uses a title-only match. A hash match in a partial
        // response is usable; an unknown end must not be exposed as a complete
        // catalogue in the ordinary browser.
        suspend fun lookup(group: String?, query: VodQuery): VodItem? {
            var cursor: PageCursor? = null
            repeat(8) {
                val page = browsePage(catalogKind, group, query, cursor, key)
                page.items.singleOrNull { it.key == key }?.let { return it }
                cursor = page.next
                if (cursor == null) return null
            }
            return null
        }
        if (hint != null) {
            try { lookup(null, VodQuery(text = hint))?.let { return it } }
            catch (e: ProviderException) {
                if (category == null || e.reason !in setOf(ProviderFailure.UNSUPPORTED, ProviderFailure.INCOMPLETE)) throw e
            }
        }
        if (category != null) lookup(category, VodQuery())?.let { return it }
        throw ProviderException(ProviderFailure.UNSUPPORTED)
    }
    internal data class SeasonRoute(val number: Int, val route: String, val title: String)
    /** Search only the selected numbered series. Preserve distinct season
     * routes, deduplicate exact repeats, never fetch episode pages here. */
    internal suspend fun discoverSeasonRoutes(series: VodItem): List<SeasonRoute> = request { api ->
        if (!isGroupedVPortalSeries(series)) incomplete()
        val base = series.providerTitle
        var route = JsonObject().apply {
            addProperty("cmd", "search"); addProperty("query", base); addProperty("limit", 100)
        }
        val found = linkedMapOf<Pair<Int, String>, SeasonRoute>()
        val visited = HashSet<String>()
        var consumed = 0L
        repeat(8) {
            if (!visited.add(api.canonicalRoute(route))) incomplete()
            val page = api.catalogue(route)
            val rows = rows(page)
            val content = rows.filterNot { it.text("type") in setOf("next", "search", "filter") }
            if (content.size > 1000) incomplete()
            consumed += content.size
            for (row in content) {
                val numbered = VPortalKinds.numbered(row) ?: continue
                if (VPortalKinds.normalized(numbered.base) != VPortalKinds.normalized(base)) continue
                val candidate = SeasonRoute(numbered.number, api.canonicalRoute(row.obj("request") ?: invalid()),
                    row.text("title") ?: invalid())
                found.putIfAbsent(numbered.number to candidate.route, candidate)
                if (found.size > 100 || found.values.sumOf { it.route.length + it.title.length } > 128_000) incomplete()
            }
            val next = rows.filter { it.text("type") == "next" }
            if (next.size > 1) incomplete()
            if (next.isEmpty()) {
                if (more(page) || count(page)?.let { it > consumed } == true ||
                    count(page) == null && content.size >= (route.text("limit")?.toIntOrNull() ?: 50) &&
                    listOf("has_more", "hasMore").none { page.text(it) in setOf("false", "0") }) incomplete()
                val anchor = series.providerRoute
                if (anchor != null && found.values.none { it.route == anchor }) incomplete()
                if (found.isEmpty()) incomplete()
                return@request found.values.sortedWith(compareBy<SeasonRoute> { it.number }.thenBy { it.route })
            }
            if (content.isEmpty()) incomplete()
            route = continuation(api, route, next.single().obj("request") ?: invalid(), content.size)
        }
        incomplete()
    }

    override suspend fun resolve(key: VodKey): PlayableStream = resolve(details(key))
    override suspend fun resolve(item: VodItem): PlayableStream {
        key(item.key)
        val listed = details(item)
        return request { it.resolve(PlaybackLocator(listed.providerRoute ?: invalid())) }
    }
    override suspend fun seasons(series: VodKey): List<VodSeason> = throw ProviderException(ProviderFailure.UNSUPPORTED)
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage = throw ProviderException(ProviderFailure.UNSUPPORTED)
}
