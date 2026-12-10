package app.lunatv.core

import com.google.gson.JsonObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Own VPortal series routes, shared root browsing, one selected series snapshot.
 * Traversal occurs only on opening a series; no catalogue-wide episodes or disk
 * storage. Explicit numbering wins; fallback numbers follow provider order. */
class VPortalSeriesRepository(
    override val sourceId: String,
    private val revision: String,
    private val session: suspend () -> VPortalApi,
    private val validate: suspend () -> Unit = {},
    private val savedSeries: VodItem? = null
) : PlayableVodRepository {
    private val browse = VPortalMovieRepository(sourceId, revision, session, validate,
        titleHint = savedSeries?.providerTitle, catalogKind = MediaKind.SERIES, categoryHint = savedSeries?.categoryId)
    override val supportsSearch = true
    override val searchRequiresAll = true
    override val deferSeasonDiscovery = true
    override val allowDuplicateCatalogPages = true
    override suspend fun categories(kind: MediaKind) = browse.categories(kind)
    override suspend fun categorySummary(kind: MediaKind) = browse.categorySummary(kind)
    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) = browse.page(kind, categoryId, cursor)
    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?) =
        browse.queryPage(kind, categoryId, query, cursor)

    private data class Task(val route: JsonObject, val season: Int?, val depth: Int, val consumed: Long = 0,
                            val variant: Int? = null)
    private data class Snapshot(val series: VodItem, val seasons: List<VodSeason>, val episodes: List<VodItem>,
                                val at: Long = System.nanoTime())
    private val lock = Mutex()
    private var active: Snapshot? = null
    private data class Group(val series: VodItem, val routes: List<VPortalMovieRepository.SeasonRoute>,
                             val complete: Boolean, val at: Long = System.nanoTime())
    private var activeGroup: Group? = null

    /** Only selected series' season headers; no episode fetch during focus. */
    private suspend fun group(series: VodKey, listed: VodItem? = null): Group? = lock.withLock {
        key(series); validate()
        val existing = activeGroup?.takeIf { it.series.key == series }
        val candidate = listed ?: existing?.series ?: savedSeries?.takeIf { it.key == series }
        if (candidate == null || !isGroupedVPortalSeries(candidate)) {
            if (activeGroup?.series?.key != series) activeGroup = null
            return@withLock null
        }
        if (existing != null && System.nanoTime() - existing.at in 0L..600_000_000_000L &&
            (candidate.providerRoute == null || existing.routes.any { it.route == candidate.providerRoute }))
            return@withLock existing
        active = null
        activeGroup = null
        // An incomplete search must not invalidate an exact catalogue route.
        val discovered = try {
            withTimeoutOrNull(20_000L) { browse.discoverSeasonRoutes(candidate) }
                ?: throw ProviderException(ProviderFailure.NETWORK, allowAutomaticRetry = false)
        } catch (e: ProviderException) {
            if (!e.allowAutomaticRetry || e.reason !in setOf(ProviderFailure.INCOMPLETE,
                    ProviderFailure.INVALID_RESPONSE, ProviderFailure.UNSUPPORTED)) throw e
            null
        }
        val routes = discovered ?: listOf(VPortalMovieRepository.SeasonRoute(
            candidate.season ?: incomplete(), candidate.providerRoute ?: incomplete(), candidate.providerTitle))
        currentCoroutineContext().ensureActive()
        validate()
        Group(candidate, routes, discovered != null).also { activeGroup = it }
    }
    private fun incomplete(): Nothing = throw ProviderException(ProviderFailure.INCOMPLETE)
    private fun unsupported(): Nothing = throw ProviderException(ProviderFailure.UNSUPPORTED)
    private fun JsonObject.text(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
    private fun JsonObject.obj(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun number(row: JsonObject, title: String, season: Boolean): Int? {
        val fields = if (season) listOf("season", "season_number") else listOf("episode", "episode_number")
        val regex = if (season) SEASON else EPISODE
        return (fields.firstNotNullOfOrNull { row.text(it)?.toIntOrNull()?.takeIf { n -> n in 1..100_000 } }
            ?: regex.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull())?.takeIf { it in 1..100_000 }
    }
    private fun count(page: JsonObject): Long? = listOf("count", "total", "total_items", "total_count")
        .filter(page::has).map { page.text(it)?.toLongOrNull()?.takeIf { n -> n in 0..1_000_000_000L } }.distinct().singleOrNull()

    private fun key(series: VodKey) { require(series.sourceId == sourceId && series.kind == MediaKind.SERIES) }
    private suspend fun snapshot(series: VodKey, listed: VodItem? = null, season: Int? = null): Snapshot {
        val grouped = group(series, listed)
        return lock.withLock {
            key(series); validate()
            val chosen = grouped?.routes?.filter { it.number == season }.orEmpty()
            if (grouped != null && chosen.isEmpty()) unsupported()
            val first = chosen.firstOrNull()
            active?.takeIf { it.series.key == series && System.nanoTime() - it.at in 0L..600_000_000_000L &&
                (first?.route ?: listed?.providerRoute)?.let { route -> route == it.series.providerRoute } != false }?.let { return@withLock it }
            // Do not retain two large selected series while loading the next one.
            val known = listed ?: active?.series?.takeIf { it.key == series }
            active = null
            val root = if (grouped != null && first != null)
                grouped.series.copy(providerRoute = first.route, season = first.number)
                else if (known?.providerRoute != null) browse.details(known) else browse.details(series)
            val api = session()
            val value = withTimeoutOrNull(30_000L) { collect(api, root, chosen) } ?: incomplete()
            if (first != null && value.episodes.any { it.season != first.number }) incomplete()
            currentCoroutineContext().ensureActive(); validate()
            active = value
            value
        }
    }

    private suspend fun collect(api: VPortalApi, series: VodItem,
                                variants: List<VPortalMovieRepository.SeasonRoute>): Snapshot {
        val pending = ArrayDeque<Task>()
        if (variants.isEmpty()) {
            val route = api.parseRoute(series.providerRoute ?: unsupported())
            val initialSeason = series.season ?: number(route, series.providerTitle, true)
            route.addProperty("limit", 50)
            pending.add(Task(route, initialSeason, 0))
        } else {
            variants.forEachIndexed { index, variant ->
                val route = api.parseRoute(variant.route).apply { addProperty("limit", 50) }
                pending.add(Task(route, variant.number, 0,
                    variant = (index + 1).takeIf { variants.size > 1 }))
            }
        }
        val visited = HashSet<Pair<Int?, String>>()
        val episodes = linkedMapOf<VodKey, VodItem>()
        val headers = linkedMapOf<Int, VodSeason>()
        val sequence = HashMap<Pair<Int, Int?>, Int>()
        var weight = 0L
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val task = pending.removeFirst()
            if (visited.size >= 64 || task.depth > 8 || pending.size > 64 ||
                !visited.add(task.variant to api.canonicalRoute(task.route))) incomplete()
            val page = api.catalogue(task.route)
            if (task.depth == 0 && task.consumed == 0L && !isGroupedVPortalSeries(series) &&
                VPortalKinds.text(task.route, "cmd") == "flick" &&
                VPortalKinds.detailKind(page, series.providerTitle) == MediaKind.MOVIE) unsupported()
            val pageSeason = number(page, page.text("title").orEmpty(), true) ?: task.season
            val rows = page.getAsJsonArray("items").map { it.asJsonObject }
            val content = rows.filterNot { it.text("type") in setOf("search", "filter", "next") }
            val next = rows.filter { it.text("type") == "next" }
            val consumed = task.consumed + content.size
            if (next.size > 1 || content.size > 1000 || consumed > 10_000 ||
                next.isEmpty() && (count(page)?.let { it > consumed } == true ||
                listOf("has_more", "hasMore").any { page.text(it) in setOf("true", "1") })) incomplete()
            if (next.isNotEmpty()) {
                if (content.isEmpty()) incomplete()
                pending.addFirst(Task(browse.continuation(api, task.route, next.single().obj("request") ?: incomplete(), content.size),
                    pageSeason, task.depth, consumed, task.variant))
            }
            for (row in content) {
                val title = row.text("title")?.takeIf { it.length <= 512 } ?: incomplete()
                when (row.text("type")) {
                    "category", "multistream" -> {
                        val child = api.checkedRoute(row.obj("request") ?: incomplete())
                        val season = number(row, title, true) ?: number(child, title, true) ?: pageSeason
                        if (season != null) headers.putIfAbsent(season, VodSeason(season, title))
                        child.addProperty("limit", 50)
                        pending.addLast(Task(child, season, task.depth + 1, variant = task.variant))
                    }
                    "stream" -> {
                        val season = number(row, title, true) ?: pageSeason ?: 1
                        val sequenceKey = season to task.variant
                        val episode = number(row, title, false) ?: ((sequence[sequenceKey] ?: 0) + 1)
                        val explicit = row.text("id") ?: row.text("fid")
                        val itemRequest = row.obj("request")
                        val variant = when {
                            itemRequest != null -> PlaylistIdentity.digest("vportal.episode.request.v1", api.canonicalRoute(itemRequest))
                            explicit != null -> PlaylistIdentity.digest("vportal.episode.direct.v1", explicit, title)
                            else -> PlaylistIdentity.digest("vportal.episode.scoped.v1", title, api.canonicalRoute(task.route))
                        }
                        val key = VodKey(sourceId, MediaKind.EPISODE, "${series.key.mediaId}:$season:$variant")
                        val locator = api.movieLocator(row, task.route, series.key.mediaId + ":" + season).opaque
                        if (locator.length > 16_384) incomplete()
                        val previous = episodes[key]
                        if (previous != null) {
                            if (previous.providerRoute != locator || previous.providerTitle != title) incomplete()
                            continue
                        }
                        sequence[sequenceKey] = maxOf(sequence[sequenceKey] ?: 0, episode)
                        val item = VodItem(key, title, vportalMetadata(api, row, page, MediaKind.EPISODE),
                            categoryId = series.categoryId, parentSeriesId = series.key.mediaId,
                            season = season, episode = episode, providerRoute = locator,
                            parentSeriesTitle = series.providerTitle, episodeVariant = task.variant)
                        weight += VodMemoryWeight.item(item)
                        if (episodes.size >= 1024 || weight > 2_000_000L) incomplete()
                        episodes[key] = item
                        headers.putIfAbsent(season, VodSeason(season))
                    }
                    else -> incomplete()
                }
            }
        }
        val numbers = episodes.values.mapNotNull { it.season }.toSet()
        return Snapshot(series, headers.values.filter { it.number in numbers }.sortedBy { it.number },
            if (variants.size > 1) episodes.values.sortedWith(
                compareBy<VodItem> { it.episode }.thenBy { it.episodeVariant })
            else episodes.values.toList())
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> {
        val known = lock.withLock { activeGroup?.series?.takeIf { it.key == series } ?: active?.series?.takeIf { it.key == series } }
            ?: savedSeries?.takeIf { it.key == series } ?: browse.details(series)
        return seasons(known)
    }
    override suspend fun seasons(series: VodItem): List<VodSeason> =
        group(series.key, series)?.let { group ->
            group.routes.distinctBy { it.number }.map { VodSeason(it.number, partialList = !group.complete) }
        } ?: snapshot(series.key, series).seasons
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
        val rows = snapshot(series, season = season).episodes.filter { it.season == season }
        val scope = PlaylistIdentity.digest("vportal.series.episodes.v1", sourceId, revision,
            series.mediaId, season.toString(), *rows.map { it.key.mediaId }.toTypedArray())
        val offset = if (cursor == null) 0 else {
            if (cursor.opaque.substringBefore(':') != scope) incomplete()
            cursor.opaque.substringAfter(':').toIntOrNull() ?: incomplete()
        }
        if (offset !in 0..rows.size) incomplete()
        val end = minOf(rows.size, offset + 50)
        return VodPagePolicy.episodes(series, season, VodPage(rows.subList(offset, end).toList(),
            if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong()))
    }

    override suspend fun details(item: VodItem): VodItem {
        if (item.key.kind == MediaKind.SERIES) return browse.details(item)
        return details(item.key)
    }
    override suspend fun details(key: VodKey): VodItem {
        require(key.sourceId == sourceId)
        if (key.kind == MediaKind.SERIES) {
            lock.withLock {
                validate()
                activeGroup?.series?.takeIf { it.key == key }?.let { return it }
                active?.series?.takeIf { it.key == key }?.let { return it }
            }
            return browse.details(key)
        }
        require(key.kind == MediaKind.EPISODE)
        val parent = key.mediaId.substringBefore(':')
        if (!parent.matches(Regex("[0-9a-f]{64}"))) unsupported()
        val season = key.mediaId.split(':').getOrNull(1)?.toIntOrNull() ?: unsupported()
        return snapshot(VodKey(sourceId, MediaKind.SERIES, parent), season = season).episodes.singleOrNull { it.key == key } ?: unsupported()
    }
    override suspend fun resolve(key: VodKey): PlayableStream = resolve(details(key))
    override suspend fun resolve(item: VodItem): PlayableStream {
        require(item.key.kind == MediaKind.EPISODE && item.key.sourceId == sourceId)
        val entry = details(item)
        val value = session().resolve(PlaybackLocator(entry.providerRoute ?: unsupported()))
        currentCoroutineContext().ensureActive(); validate()
        return value
    }

    private companion object {
        val SEASON = Regex("(?iu)(?:season|сезон|staffel|\\bS)\\s*[:._-]?\\s*(\\d+)")
        val EPISODE = Regex("(?iu)(?:episode|эпизод|серия|folge|\\bE)\\s*[:._-]?\\s*(\\d+)")
    }
}
