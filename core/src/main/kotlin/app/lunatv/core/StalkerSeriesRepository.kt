package app.lunatv.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.net.URLEncoder
import app.lunatv.core.StalkerApi.SeriesNamespace as Namespace
import app.lunatv.core.StalkerApi.SeriesRow as Row

/** Source/revision-scoped adapter. Provider identifiers, not titles or TMDB, identify playback. */
class StalkerSeriesRepository(
    override val sourceId: String,
    private val revision: String,
    private val session: suspend () -> StalkerApi,
    private val validate: suspend () -> Unit = {},
    private val savedSeries: VodItem? = null
) : PlayableVodRepository {
    private data class Root(val ns: Namespace, val id: String)
    private data class Season(val number: Int, val row: Row)
    private data class Episode(val item: VodItem, val command: String, val parameter: Int?)
    private data class Group(val ns: Namespace, val id: String?)
    private data class Saved<T>(val value: T, val at: Long = System.nanoTime()) {
        fun fresh() = System.nanoTime() - at in 0L..600_000_000_000L
    }
    private val lock = Mutex()
    private fun rowWeight(row: Row): Long = 128L + row.id.length + (row.title?.length ?: 0) +
        (row.categoryId?.length ?: 0) + (row.command?.length ?: 0) +
        8L * row.episodeNumbers.size + VodMemoryWeight.metadata(row.metadata)
    private val roots = WeightedVodCache<Root, Row>(256, 1_000_000L, 600_000_000_000L, ::rowWeight)
    private var seasonsCache: Pair<Root, Saved<List<Season>>>? = null
    private var episodeCache: Pair<Pair<Root, Int>, Saved<List<Episode>>>? = null
    private var namespaces: List<Namespace>? = null

    private fun failure(): Nothing = throw ProviderException(ProviderFailure.INCOMPLETE)
    private fun unavailable(): Nothing = throw ProviderException(ProviderFailure.UNSUPPORTED)
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun decode(s: String): String = URLDecoder.decode(s, "UTF-8").also {
        require(it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl))
    }
    /** Accept explicit numbers in provider labels, never ordinal positions or opaque IDs. */
    private fun labelNumber(title: String?, season: Boolean): Int? {
        val label = title?.trim() ?: return null
        val words = if (season) "season|сезон" else "episode|эпизод|серия"
        val number = label.toIntOrNull() ?: Regex("(?i)^(?:$words)\\s*#?\\s*([0-9]+)$")
            .matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
        return number?.takeIf { it in 1..100_000 }
    }
    private fun rootId(root: Root) = "${root.ns.name}:${encode(root.id)}"
    private fun root(value: String): Root {
        val parts = value.split(':', limit = 2)
        require(parts.size == 2)
        return Root(Namespace.valueOf(parts[0]), decode(parts[1])).also { require(rootId(it) == value) }
    }
    private fun root(key: VodKey): Root {
        require(key.sourceId == sourceId && key.kind == MediaKind.SERIES)
        return root(key.mediaId)
    }
    private fun rootKey(root: Root) = VodKey(sourceId, MediaKind.SERIES, rootId(root))
    private fun groupId(group: Group) = rootId(Root(group.ns, requireNotNull(group.id)))
    private fun group(value: String): Group = root(value).let { Group(it.ns, it.id) }
    private fun item(root: Root, row: Row) = VodItem(rootKey(root),
        row.title ?: unavailable(), row.metadata, categoryId = row.categoryId?.let { groupId(Group(root.ns, it)) })

    private suspend fun <T> request(block: suspend (StalkerApi) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            validate()
            val result = block(session())
            currentCoroutineContext().ensureActive()
            validate()
            result
        }
    }
    private fun remember(root: Root, row: Row) {
        roots.put(root, row)
    }
    private fun cached(root: Root) = roots.get(root)

    /** Only explicit endpoint unsupported is optional. Auth/network errors propagate. */
    private suspend fun available(api: StalkerApi): Pair<List<Namespace>, List<VodCategory>> {
        val supported = ArrayList<Namespace>()
        val categories = ArrayList<VodCategory>()
        for (ns in Namespace.entries) {
            val rows = try { api.seriesCategories(ns) }
                catch (e: ProviderException) {
                    if (e.reason == ProviderFailure.UNSUPPORTED) continue
                    throw e
                }
            supported.add(ns)
            for (row in rows) categories.add(VodCategory(groupId(Group(ns, row.id)), row.title))
        }
        if (supported.isEmpty()) unavailable()
        namespaces = supported.toList()
        return supported to categories
    }
    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        require(kind == MediaKind.SERIES)
        return request { available(it).second }
    }

    override suspend fun categorySummary(kind: MediaKind): VodCategorySummary {
        require(kind == MediaKind.SERIES)
        return request { api ->
            val (supported, rows) = available(api)
            val counts = linkedMapOf<String, Long?>()
            for (ns in supported) counts[ns.type] = api.vodEndpointCount(ns)
            VodCategorySummary(rows, counts)
        }
    }

    /** Root catalogue retains server pages and traverses modern then legacy.
     * Raw mixed VOD totals are never displayed as the number of series. */
    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage {
        require(kind == MediaKind.SERIES)
        val parts = cursor?.opaque?.split(':')
        return request { api ->
            val groups = if (categoryId != null) listOf(group(categoryId)) else
                (namespaces ?: available(api).first).map { Group(it, null) }
            val scope = PlaylistIdentity.digest("stalker.series.root.v1", sourceId, revision, categoryId.orEmpty(),
                *groups.map { it.ns.name }.toTypedArray())
            if (parts != null) require(parts.size == 7 && parts[0] == scope)
            var index = parts?.get(1)?.toIntOrNull() ?: if (parts == null) 0 else failure()
            var page = parts?.get(2)?.toIntOrNull() ?: if (parts == null) 1 else failure()
            var count = parts?.get(3)?.toLongOrNull() ?: if (parts == null) 0L else failure()
            var total = parts?.get(4)?.takeUnless { it == "-" }?.toLongOrNull()
            var stride = parts?.get(5)?.takeUnless { it == "-" }?.toIntOrNull()
            val seen = HashSet<String>()
            parts?.get(6)?.takeIf { it.isNotEmpty() }?.let { seen.add(it) }
            require(index in groups.indices && page in 1..12_000 && count in 0L..1_000_000L)
            repeat(32) {
                val g = groups[index]
                val result = api.seriesPage(g.ns, page, categoryId = g.id)
                if (total != null && result.total != null && total != result.total ||
                    stride != null && result.pageSize != null && stride != result.pageSize) failure()
                if (total == null) total = result.total
                if (stride == null) stride = result.pageSize
                count += result.rawCount
                if (count > 1_000_000L || total?.let { count > it } == true ||
                    stride?.let { result.rawCount > it } == true) failure()
                if (result.rawCount == 0 && total?.let { count != it } == true) failure()
                if (result.rawCount > 0 && !seen.add(result.fingerprint)) failure()
                val done = result.rawCount == 0 || total?.let { count == it } == true
                if (!done && (page == 12_000 || total != null &&
                        stride?.let { result.rawCount != it } == true)) failure()
                val rows = result.rows.map { row ->
                    val r = Root(g.ns, row.id)
                    remember(r, row)
                    item(r, row)
                }
                val next = if (done) {
                    if (index + 1 == groups.size) null else PageCursor("$scope:${index + 1}:1:0:-:-:")
                } else PageCursor("$scope:$index:${page + 1}:$count:${total ?: "-"}:${stride ?: "-"}:${result.fingerprint}")
                if (rows.isNotEmpty() || next == null)
                    return@request VodPagePolicy.catalog(sourceId, kind, VodPage(rows, next))
                if (done) {
                    index++; page = 1; count = 0; total = null; stride = null; seen.clear()
                } else page++
            }
            failure()
        }
    }

    /** Bounded full list only for one series' season headers or ONE season's episodes.
     * Unpaged arrays are accepted only on these detail routes. */
    private suspend fun collect(api: StalkerApi, root: Root, seasonId: String? = null,
                                limit: Int): List<Row> {
        val rows = ArrayList<Row>()
        val ids = HashSet<String>()
        var raw = 0L
        var weight = 0L
        var total: Long? = null
        var stride: Int? = null
        for (p in 1..64) {
            currentCoroutineContext().ensureActive()
            val part = api.seriesPage(root.ns, p, seriesId = root.id, seasonId = seasonId)
            if (total != null && part.total != null && total != part.total ||
                stride != null && part.pageSize != null && stride != part.pageSize) failure()
            if (total == null) total = part.total
            if (stride == null) stride = part.pageSize
            raw += part.rawCount
            if (raw > limit || total?.let { raw > it || it > limit } == true) failure()
            for (row in part.rows) {
                if (!ids.add(row.id)) failure()
                weight += rowWeight(row)
                // Detail routes are bounded in aggregate as well as per response.
                if (weight > 4_000_000L) failure()
                rows.add(row)
            }
            if (part.rawCount == 0) {
                if (total?.let { raw != it } == true) failure()
                return rows
            }
            if (total?.let { raw == it } == true ||
                part.unpagedArray && total == null && stride == null) return rows
            if (total != null && stride?.let { part.rawCount != it } == true) failure()
        }
        failure()
    }

    private suspend fun legacy(api: StalkerApi, root: Root): Row {
        cached(root)?.takeIf { it.command != null && it.episodeNumbers.isNotEmpty() }?.let { return it }
        return collect(api, root, limit = 1024).singleOrNull { it.id == root.id }
            ?.also { remember(root, it) } ?: unavailable()
    }
    private suspend fun seasonRows(api: StalkerApi, root: Root): List<Season> {
        seasonsCache?.takeIf { it.first == root && it.second.fresh() }?.let { return it.second.value }
        val value = if (root.ns == Namespace.LEGACY) {
            // Legacy protocol exposes a flat set of explicit episode numbers.
            val row = legacy(api, root)
            if (row.command == null || row.episodeNumbers.isEmpty()) unavailable()
            listOf(Season(1, row))
        } else {
            collect(api, root, limit = 256).map { row ->
                val n = row.seasonNumber ?: labelNumber(row.title, true) ?: unavailable()
                Season(n, row)
            }.also { if (it.map { s -> s.number }.distinct().size != it.size) failure() }
                .sortedBy { it.number }
        }
        seasonsCache = root to Saved(value)
        return value
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> {
        val root = root(series)
        return request { api -> seasonRows(api, root).map {
            VodSeason(it.number, if (root.ns == Namespace.MODERN) it.row.title else null,
                if (root.ns == Namespace.MODERN) it.row.metadata else VodMetadata())
        } }
    }

    private fun episodeKey(root: Root, season: Int, variant: String) =
        VodKey(sourceId, MediaKind.EPISODE, "${rootId(root)}:$season:$variant")

    private data class EpisodeRoute(val root: Root, val season: Int)
    private fun route(key: VodKey): EpisodeRoute {
        require(key.sourceId == sourceId && key.kind == MediaKind.EPISODE)
        val parts = key.mediaId.split(':', limit = 4)
        require(parts.size == 4 && parts[3].isNotEmpty())
        val season = parts[2].toIntOrNull()?.takeIf { it in 1..100_000 } ?: unavailable()
        return EpisodeRoute(root("${parts[0]}:${parts[1]}"), season)
    }
    private suspend fun episodeRows(api: StalkerApi, root: Root, number: Int): List<Episode> {
        val cacheKey = root to number
        episodeCache?.takeIf { it.first == cacheKey && it.second.fresh() }?.let { return it.second.value }
        val season = seasonRows(api, root).singleOrNull { it.number == number } ?: unavailable()
        fun entry(row: Row, episode: Int, parameter: Int?, variant: String): Episode {
            val command = row.command ?: unavailable()
            val key = episodeKey(root, number, variant)
            return Episode(VodItem(key,
                if (parameter == null) row.title ?: "Episode $episode" else "Episode $episode",
                if (parameter == null) row.metadata else VodMetadata(),
                parentSeriesId = rootId(root), season = number, episode = episode), command, parameter)
        }
        val value = if (season.row.episodeNumbers.isNotEmpty() && season.row.command != null) {
            season.row.episodeNumbers.sorted().map {
                entry(season.row, it, it, "n:$it")
            }
        } else {
            if (root.ns == Namespace.LEGACY) unavailable()
            collect(api, root, season.row.id, limit = 1024).map { row ->
                val n = row.episodeNumber ?: labelNumber(row.title, false) ?: unavailable()
                entry(row, n, null, "id:${encode(row.id)}")
            }.sortedWith(compareBy({ it.item.episode }, { it.item.key.mediaId }))
        }
        if (value.size > 1024 || value.map { it.item.key }.distinct().size != value.size) failure()
        // Numbered episodes can share one command object; count its size only once.
        val weight = value.sumOf { VodMemoryWeight.item(it.item) } +
            value.map { it.command }.distinct().sumOf { it.length.toLong() }
        if (weight > 4_000_000L) failure()
        episodeCache = cacheKey to Saved(value)
        return value
    }

    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
        val root = root(series)
        return request { api ->
            val rows = episodeRows(api, root, season).map { it.item }
            val scope = PlaylistIdentity.digest("stalker.series.episodes.v1", sourceId, revision,
                rootId(root), season.toString(), *rows.map { it.key.mediaId }.toTypedArray())
            val offset = if (cursor == null) 0 else {
                require(cursor.opaque.substringBefore(':') == scope)
                cursor.opaque.substringAfter(':').toIntOrNull() ?: failure()
            }
            require(offset in 0..rows.size)
            val end = minOf(rows.size, offset + 50)
            VodPagePolicy.episodes(series, season, VodPage(rows.subList(offset, end).toList(),
                if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong()))
        }
    }

    private suspend fun findEpisode(api: StalkerApi, key: VodKey): Episode {
        val route = route(key)
        return episodeRows(api, route.root, route.season).singleOrNull { it.item.key == key } ?: unavailable()
    }

    override suspend fun details(key: VodKey): VodItem = request { api ->
        if (key.kind == MediaKind.EPISODE) findEpisode(api, key).item
        else {
            val root = root(key)
            // A saved favorite is only a descriptive title for its exact key.
            // Modern movie_id returns seasons, not root metadata. Verify the
            // actual season route rather than scanning the whole catalogue.
            if (root.ns == Namespace.MODERN && cached(root) == null && savedSeries?.key == key) {
                seasonRows(api, root)
                return@request VodItem(key, savedSeries.providerTitle)
            }
            val row = cached(root) ?: if (root.ns == Namespace.LEGACY) legacy(api, root) else {
                // Modern movie_id route returns seasons, NOT a series detail object.
                // Bounded root lookup, never interpret a season as a series.
                var match: Row? = null
                val seen = HashSet<String>()
                for (page in 1..16) {
                    val response = api.seriesPage(root.ns, page)
                    match = response.rows.firstOrNull { it.id == root.id }
                    if (match != null || response.rawCount == 0 || !seen.add(response.fingerprint)) break
                }
                match?.also { remember(root, it) } ?: unavailable()
            }
            item(root, row)
        }
    }

    override suspend fun resolve(key: VodKey): PlayableStream = request { api ->
        val episode = findEpisode(api, key)
        api.episodeStream(episode.command, episode.parameter)
    }
}
