package app.lunatv.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Derive only fixed same-origin API endpoints from the configured portal address. */
internal object StalkerEndpoints {
    fun candidates(raw: String): List<HttpUrl> {
        val url = raw.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid portal address")
        require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
        val segments = url.pathSegments.dropLastWhile { it.isEmpty() }
        if (segments.lastOrNull() == "portal.php" || segments.takeLast(2) == listOf("server", "load.php"))
            return listOf(url)
        require(segments.lastOrNull()?.endsWith(".php", ignoreCase = true) != true)
        val root = if (segments.lastOrNull() == "c") segments.dropLast(1) else segments
        fun endpoint(prefix: List<String>, suffix: List<String>): HttpUrl {
            val b = url.newBuilder().encodedPath("/")
            (prefix + suffix).forEach { b.addPathSegment(it) }
            return b.build()
        }
        val paths = buildList {
            if (root.lastOrNull() == "stalker_portal") {
                add(endpoint(root, listOf("server", "load.php")))
                add(endpoint(root, listOf("portal.php")))
            } else {
                if (segments.lastOrNull() == "c") add(endpoint(segments, listOf("portal.php")))
                add(endpoint(root, listOf("portal.php")))
                add(endpoint(root, listOf("server", "load.php")))
                add(endpoint(root, listOf("stalker_portal", "server", "load.php")))
            }
        }
        return paths.distinct()
    }
}

/** One configured source and one authorized session. No catalogue or token is
 * persisted here. No encryption or keystore calls on the request path.
 * Explicit provider refusal is never an invitation to try another identity. */
class StalkerApi(connection: Connection) : AutoCloseable {
    private val saved = SourceInput.validate(SourceKind.STALKER, connection)
    private val endpoints = StalkerEndpoints.candidates(saved.endpoint)
    private val lock = Mutex()
    private val closed = AtomicBoolean(false)
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private class Session(val endpoint: HttpUrl, val token: String)
    private var session: Session? = null
    private var preferred: HttpUrl? = null

    init {
        require(saved.userAgent.all { it.code in 32..126 })
        require(saved.username.isEmpty() == saved.password.isEmpty())
    }

    /** Explicit access check can refresh the session. Ordinary consumers reuse it. */
    suspend fun validateAccess(refresh: Boolean = false) {
        lock.withLock {
            checkOpen()
            if (session != null && !refresh) return@withLock
            session = null
            val authenticated = authenticate()
            currentCoroutineContext().ensureActive()
            checkOpen()
            session = authenticated
        }
    }

    class LiveChannel(val id: String, val title: String, val categoryId: String?,
                      val number: String?, val epgId: String?, val logo: String?, val command: String,
                      val archiveEnabled: Boolean? = null) {
        override fun toString() = "StalkerLiveChannel(redacted)"
    }

    private suspend fun activeSession(stale: Session? = null): Session = lock.withLock {
        checkOpen()
        session?.takeIf { it !== stale }?.let { return@withLock it }
        session = null
        val next = authenticate()
        currentCoroutineContext().ensureActive()
        checkOpen()
        session = next
        next
    }

    private suspend fun authorized(action: String, params: Map<String, String> = emptyMap(),
                                   limit: Long = 1_048_576L, type: String = "itv"): JsonElement {
        val first = activeSession()
        return try {
            request(first.endpoint, action, first.token, params, type = type, limit = limit)
        } catch (e: ProviderException) {
            if (e.reason != ProviderFailure.AUTHENTICATION) throw e
            val renewed = activeSession(first)
            try {
                request(renewed.endpoint, action, renewed.token, params, type = type, limit = limit)
            } catch (second: ProviderException) {
                if (second.reason == ProviderFailure.AUTHENTICATION) lock.withLock {
                    if (session === renewed) session = null
                }
                throw second
            }
        }.also {
            currentCoroutineContext().ensureActive()
            checkOpen()
        }
    }

    suspend fun liveCategories(): List<Category> {
        val js = authorized("get_genres")
        if (!js.isJsonArray || js.asJsonArray.size() > 10_000) invalid()
        val rows = linkedMapOf<String, Category>()
        for (value in js.asJsonArray) {
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val id = clean(row.scalar("id"), 128) ?: invalid()
            if (id == "*") continue
            val name = clean(row.scalar("title"), 512) ?: invalid()
            if (rows.put(id, Category(id, name)) != null) invalid()
        }
        return rows.values.toList()
    }

    /** Full live snapshot. Refuse a truncated/duplicate/invalid response rather
     * than silently deleting previously published channels. */
    suspend fun liveChannels(): List<LiveChannel> {
        val js = authorized("get_all_channels", limit = 32L * 1024 * 1024)
        val rows = parseLiveRows(js, 100_000)
        val total = js.takeIf { it.isJsonObject }?.asJsonObject?.scalar("total_items")
        if (total != null && total.toLongOrNull() != rows.size.toLong()) incomplete()
        return rows
    }

    /** Prefer bounded pages. Only a first-page unsupported/invalid API can
     * trigger the legacy full-list fallback, before any rows are staged. */
    suspend fun scanLiveChannels(retryPages: Boolean = false,
                                 onAttempt: (Int) -> Unit = {},
                                 continueAfterGap: Boolean = false,
                                 onGap: (Int, ProviderFailure) -> Unit = { _, _ -> },
                                 onPage: suspend (List<LiveChannel>) -> Unit) {
        suspend fun read(page: Int): LivePage {
            onAttempt(page)
            var retries = 0
            while (true) {
                try { return orderedLivePage(page) }
                catch (e: ProviderException) {
                    if (!retryPages || retries >= 2 || e.reason !in setOf(
                            ProviderFailure.NETWORK, ProviderFailure.INVALID_RESPONSE, ProviderFailure.INCOMPLETE))
                        throw e
                    delay(500L shl retries)
                    retries++
                }
            }
        }
        val first = try {
            read(1)
        } catch (e: ProviderException) {
            if (e.reason !in setOf(ProviderFailure.UNSUPPORTED, ProviderFailure.INVALID_RESPONSE)) throw e
            onPage(liveChannels())
            return
        }
        var expected: Long? = first.total
        var size: Int? = first.pageSize
        val ids = HashSet<String>()
        var page = 1
        var consumed = 0L
        var gapCount = 0
        var consecutiveGaps = 0
        var firstGap: ProviderException? = null

        // Only a stable, known stride/total can establish the offset after a
        // missing page. Never certify a gap-containing scan as complete.
        fun skipGap(error: ProviderException): Boolean {
            val total = expected ?: return false
            val stride = size ?: return false
            if (!continueAfterGap || page == 1 || consumed != (page - 1L) * stride ||
                consumed >= total || gapCount >= 16 || consecutiveGaps >= 2 ||
                error.reason !in setOf(ProviderFailure.NETWORK, ProviderFailure.INVALID_RESPONSE,
                    ProviderFailure.INCOMPLETE)) return false
            if (firstGap == null) firstGap = error
            onGap(page, error.reason)
            gapCount++
            consecutiveGaps++
            consumed += minOf(stride.toLong(), total - consumed)
            return true
        }
        fun finish() { firstGap?.let { throw it } }
        var current: LivePage? = first
        while (true) {
            currentCoroutineContext().ensureActive()
            checkOpen()
            val value = current ?: try { read(page) } catch (e: ProviderException) {
                if (!skipGap(e)) throw e
                if (consumed == expected) { finish(); return }
                if (page >= 12_000) incomplete()
                page++
                continue
            }
            current = null
            val total = value.total
            if (total != null && expected != null && total != expected) incomplete()
            if (expected == null) expected = total
            if (value.pageSize != null && size != null && value.pageSize != size) incomplete()
            if (size == null) size = value.pageSize
            val n = value.rows.size
            if (size != null && n > size || consumed + n > 100_000L ||
                expected?.let { consumed + n > it } == true) incomplete()
            val done = expected != null && consumed + n == expected
            val bad = (n == 0 && expected != null && !done) ||
                (!done && expected != null && size != null && n != size) ||
                value.rows.any { it.id in ids }
            if (bad) {
                val error = ProviderException(ProviderFailure.INCOMPLETE)
                if (!skipGap(error)) throw error
                if (consumed == expected) { finish(); return }
                if (page >= 12_000) incomplete()
                page++
                continue
            }
            if (n == 0) {
                if (ids.isEmpty()) incomplete()
                finish()
                return
            }
            ids.addAll(value.rows.map { it.id })
            consumed += n
            consecutiveGaps = 0
            onPage(value.rows)
            if (done) { finish(); return }
            if (page >= 12_000) incomplete()
            page++
        }
    }

    private class LivePage(val rows: List<LiveChannel>, val total: Long?, val pageSize: Int?)

    private suspend fun orderedLivePage(page: Int): LivePage {
        val js = authorized("get_ordered_list", mapOf("genre" to "*", "fav" to "0", "p" to page.toString()),
            limit = 2L * 1024 * 1024)
        val obj = js.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        // Numeric metadata, when supplied, must be valid; do not silently
        // interpret corrupt counts as an unknown-length catalogue.
        val total = if (obj.has("total_items"))
            obj.scalar("total_items")?.toLongOrNull()?.takeIf { it in 0..100_000 } ?: incomplete()
        else null
        val size = if (obj.has("max_page_items"))
            obj.scalar("max_page_items")?.toIntOrNull()?.takeIf { it in 1..5_000 } ?: incomplete()
        else null
        return LivePage(parseLiveRows(obj, 5_000), total, size)
    }

    private suspend fun parseLiveRows(js: JsonElement, maxRows: Int): List<LiveChannel> {
        val data = if (js.isJsonArray) js.asJsonArray else
            js.takeIf { it.isJsonObject }?.asJsonObject?.get("data")
                ?.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
        if (data.size() > maxRows) incomplete()
        val rows = ArrayList<LiveChannel>(data.size())
        val ids = HashSet<String>()
        val endpoint = activeSession().endpoint
        val artworkBase = endpoint.newBuilder().apply {
            if (endpoint.pathSegments.takeLast(2) == listOf("server", "load.php"))
                removePathSegment(endpoint.pathSegments.lastIndex)
            setPathSegment(endpoint.pathSegments.lastIndex -
                if (endpoint.pathSegments.takeLast(2) == listOf("server", "load.php")) 1 else 0, "")
        }.build()
        for (value in data) {
            currentCoroutineContext().ensureActive()
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val id = clean(row.scalar("id"), 128) ?: invalid()
            if (!ids.add(id)) incomplete()
            val title = clean(row.scalar("name"), 512) ?: invalid()
            val cmd = clean(row.scalar("cmd"), 8192) ?: invalid()
            val logo = clean(row.scalar("logo"), 8192)?.let { artworkBase.resolve(it) }
                ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.fragment == null &&
                    it.query == null }?.toString()?.let(ArtworkPolicy::url)
            rows.add(LiveChannel(id, title, clean(row.scalar("tv_genre_id"), 128),
                clean(row.scalar("number"), 32), clean(row.scalar("xmltv_id"), 512), logo, cmd,
                stalkerArchiveHint(row.scalar("enable_tv_archive"), row.scalar("tv_archive_duration"))))
        }
        return rows
    }

    /** Never persist create_link results or forward portal authorization to a media host. */
    suspend fun liveStream(command: String): PlayableStream {
        require(clean(command, 8192) == command)
        val js = authorized("create_link", mapOf("cmd" to command, "series" to "",
            "forced_storage" to "undefined", "disable_ad" to "0", "download" to "0"))
        return streamFrom(js)
    }


    /** Remote VOD rows are descriptive plus an opaque provider command.
     * Commands never enter VodItem, TMDB or persisted library keys. */
    class Movie(val id: String, val title: String, val categoryId: String?,
                val metadata: VodMetadata, val command: String) {
        fun item(sourceId: String) = VodItem(VodKey(sourceId, MediaKind.MOVIE, id),
            title, metadata, categoryId = categoryId)
        override fun toString() = "StalkerMovie(redacted)"
    }

    /** Counts refer to the unfiltered portal page, which may contain legacy series. */
    class MoviePage(val movies: List<Movie>, val rawCount: Int, val total: Long?,
                    val pageSize: Int?, val fingerprint: String) {
        override fun toString() = "StalkerMoviePage(redacted)"
    }

    private val movieLock = Any()
    private val movieCache = WeightedVodCache<String, Movie>(1_000, 1_000_000L, 600_000_000_000L,
        weigh = { 128L + it.id.length + it.title.length + (it.categoryId?.length ?: 0) +
            it.command.length + VodMemoryWeight.metadata(it.metadata) })

    private fun cachedMovie(id: String): Movie? = synchronized(movieLock) { movieCache.get(id) }

    private fun rememberMovies(rows: List<Movie>) = synchronized(movieLock) {
        checkOpen()
        for (row in rows) movieCache.put(row.id, row)
    }

    private fun vodRows(js: JsonElement, maxRows: Int): com.google.gson.JsonArray {
        val data = if (js.isJsonArray) js.asJsonArray else
            js.takeIf { it.isJsonObject }?.asJsonObject?.get("data")
                ?.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
        if (data.size() > maxRows) incomplete()
        return data
    }

    suspend fun movieCategories(): List<VodCategory> = vodCategories("vod")

    private suspend fun vodCategories(type: String): List<VodCategory> {
        val data = vodRows(authorized("get_categories", type = type), 2_000)
        val rows = linkedMapOf<String, VodCategory>()
        for (value in data) {
            currentCoroutineContext().ensureActive()
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val id = clean(row.scalar("id"), 128) ?: invalid()
            if (id == "*") continue
            val title = clean(row.scalar("title"), 512) ?: clean(row.scalar("name"), 512) ?: invalid()
            if (rows.put(id, VodCategory(id, title)) != null) incomplete()
        }
        return rows.values.toList()
    }

    /** Read one page only. Never fetch the complete VOD catalogue into RAM.
     * The caller uses rawCount/total/pageSize to advance even if a page
     * contains only legacy series. No server-search capability is assumed. */
    suspend fun moviePage(categoryId: String?, page: Int, query: VodQuery = VodQuery()): MoviePage {
        if (query.year != null || query.order !in setOf(VodOrder.SOURCE, VodOrder.TITLE_ASC))
            throw ProviderException(ProviderFailure.UNSUPPORTED)
        val result = readMoviePage(categoryId, page, searchHint = query.text.trim().takeIf { it.isNotEmpty() },
            sortBy = if (query.order == VodOrder.TITLE_ASC) "name" else "added")
        // A server ignoring search is an unsupported query, not a local page filter.
        if (query.text.isNotBlank() && result.movies.any {
                !CatalogQueryPolicy.matches(query.text, it.title, it.metadata.originalTitle)
            }) throw ProviderException(ProviderFailure.UNSUPPORTED)
        return result
    }

    private suspend fun readMoviePage(categoryId: String?, page: Int,
                                      movieId: String? = null, searchHint: String? = null,
                                      sortBy: String = "added"): MoviePage {
        require(page in 1..12_000)
        require(categoryId == null || clean(categoryId, 128) == categoryId)
        val params = linkedMapOf("p" to page.toString())
        if (movieId != null) params["movie_id"] = movieId
        else {
            params.putAll(mapOf("category" to (categoryId ?: "*"), "genre" to "*", "fav" to "0",
                "sortby" to sortBy))
            if (searchHint != null) params["search"] = searchHint
        }
        val js = authorized("get_ordered_list", params, limit = 2L * 1024 * 1024, type = "vod")
        val data = vodRows(js, 1_000)
        val obj = js.takeIf { it.isJsonObject }?.asJsonObject
        val total = if (obj?.has("total_items") == true)
            obj.scalar("total_items")?.toLongOrNull()?.takeIf { it in 0..1_000_000L } ?: incomplete()
        else null
        val size = if (obj?.has("max_page_items") == true)
            obj.scalar("max_page_items")?.toIntOrNull()?.takeIf { it in 1..1_000 } ?: incomplete()
        else null
        if (size != null && data.size() > size || total != null && data.size().toLong() > total)
            incomplete()
        if (total != null && size != null) {
            val offset = (page - 1L) * size
            if (data.size().toLong() != (total - offset).coerceIn(0L, size.toLong())) incomplete()
        } else if (page == 1 && data.size() == 0 && total != null && total > 0) incomplete()

        val metadata = vodMetadataReader(MetadataKind.MOVIE)
        val movies = ArrayList<Movie>(data.size())
        val ids = HashSet<String>()
        for (value in data) {
            currentCoroutineContext().ensureActive()
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val id = clean(row.scalar("id"), 128) ?: invalid()
            if (!ids.add(id)) incomplete()
            val series = row.scalar("is_series")?.lowercase(java.util.Locale.ROOT)
            if (series != null && series !in setOf("0", "false", "no", "1", "true", "yes")) invalid()
            val numbers = row.get("series")
            if (series in setOf("1", "true", "yes") ||
                numbers?.takeIf { it.isJsonArray }?.asJsonArray?.size()?.let { it > 0 } == true ||
                (row.scalar("season_number")?.toIntOrNull() ?: 0) > 0 ||
                (row.scalar("episode_number")?.toIntOrNull() ?: 0) > 0 ||
                (row.scalar("series_number")?.toIntOrNull() ?: 0) > 0) continue
            // A title with no provider command is not yet a playable movie.
            val command = clean(row.scalar("cmd"), 8192) ?: continue
            val original = clean(row.scalar("o_name"), 512)
            val title = clean(row.scalar("name"), 512) ?: original ?: invalid()
            val category = clean(row.scalar("category_id"), 128)?.takeUnless { it == "*" || it == "0" }
                ?: categoryId?.takeUnless { it == "*" || it == "0" }
            if (categoryId != null && categoryId != "*" && categoryId != "0" && category != categoryId)
                incomplete()
            movies.add(Movie(id, title, category, metadata(row), command))
        }
        currentCoroutineContext().ensureActive()
        rememberMovies(movies)
        return MoviePage(movies, data.size(), total, size,
            PlaylistIdentity.digest("stalker.movie.page", *ids.sorted().toTypedArray()))
    }

    /** Cold history contains only a provider ID; try exact lookup, a title
     * hint, then a bounded scan. Never select by title alone. */
    suspend fun movie(id: String, titleHint: String? = null): Movie {
        require(clean(id, 128) == id)
        checkOpen()
        cachedMovie(id)?.let { return it }
        suspend fun optional(block: suspend () -> MoviePage): MoviePage? = try {
            block()
        } catch (e: ProviderException) {
            if (e.reason !in setOf(ProviderFailure.UNSUPPORTED, ProviderFailure.INVALID_RESPONSE,
                    ProviderFailure.INCOMPLETE)) throw e
            null
        }
        optional { readMoviePage(null, 1, movieId = id) }
            ?.movies?.firstOrNull { it.id == id }?.let { return it }

        suspend fun scan(hint: String?, limit: Int): Movie? {
            val seen = HashSet<String>()
            var consumed = 0L
            for (p in 1..limit) {
                currentCoroutineContext().ensureActive()
                val page = if (hint == null) readMoviePage(null, p)
                    else optional { readMoviePage(null, p, searchHint = hint) } ?: return null
                page.movies.firstOrNull { it.id == id }?.let { return it }
                consumed += page.rawCount
                if (page.rawCount == 0 || !seen.add(page.fingerprint) ||
                    page.total?.let { consumed >= it } == true) return null
            }
            return null
        }
        clean(titleHint, 120)?.let { scan(it, 8) }?.let { return it }
        scan(null, 16)?.let { return it }
        throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    private suspend fun vodMetadataReader(kind: MetadataKind? = null): (JsonObject) -> VodMetadata {
        val endpoint = activeSession().endpoint
        val base = endpoint.toString().substringBeforeLast('/').removeSuffix("/server") + "/"
        val artworkBase = base.toHttpUrlOrNull() ?: invalid()
        fun artwork(raw: String?): String? = clean(raw, 8192)?.let { artworkBase.resolve(it) }
            ?.takeIf { url ->
                url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
                    listOf(saved.username, saved.password, saved.mac, saved.serial, saved.deviceId,
                        saved.deviceId2, saved.signature).filter { it.isNotBlank() }
                        .none { it in url.pathSegments }
            }?.toString()?.let(ArtworkPolicy::url)
        fun text(raw: String?, limit: Int): String? = raw?.trim()?.takeIf {
            it.isNotEmpty() && it != "null" && it.length <= limit &&
                it.none { ch -> ch.isISOControl() && ch !in "\n\r\t" }
        }
        fun rating(raw: String?): Double? = raw?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it <= 10 }
        return { row ->
            // Only explicit external identifiers from a movie or series root.
            // Portal IDs and season/episode IDs are not TMDB series identifiers.
            val externalIds = kind?.let { type ->
                val tmdb = listOf("tmdb_id", "tmdb").mapNotNull { field ->
                    row.scalar(field)?.trim()?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
                }.distinct().singleOrNull()
                val imdb = listOf("imdb_id", "imdb").mapNotNull { field ->
                    row.scalar(field)?.trim()?.takeIf { it.matches(Regex("tt[0-9]{7,12}")) }
                }.distinct().singleOrNull()
                if (tmdb == null && imdb == null) null else ExternalMediaIds(type, tmdb, imdb)
            }
            VodMetadata(
                externalIds = externalIds,
                originalTitle = clean(row.scalar("o_name"), 512),
                overview = text(row.scalar("description"), 4096),
                year = row.scalar("year")?.take(4)?.toIntOrNull()?.takeIf { it in 1800..2200 },
                rating = rating(row.scalar("rating_imdb")) ?: rating(row.scalar("rating_kinopoisk")),
                poster = artwork(row.scalar("screenshot_uri")) ?: artwork(row.scalar("pic")),
                genres = text(row.scalar("genres_str"), 4096)?.split(',')
                    ?.mapNotNull { clean(it, 128) }?.take(40).orEmpty()
            )
        }
    }

    /** Modern type=series and legacy type=vod IDs are independent namespaces. */
    enum class SeriesNamespace(internal val type: String) { MODERN("series"), LEGACY("vod") }

    class SeriesRow(val id: String, val title: String?, val categoryId: String?,
                    val metadata: VodMetadata, val command: String?,
                    val seasonNumber: Int?, val episodeNumber: Int?,
                    val episodeNumbers: List<Int>) {
        override fun toString() = "StalkerSeriesRow(redacted)"
    }

    class SeriesPage(val rows: List<SeriesRow>, val rawCount: Int, val total: Long?,
                     val pageSize: Int?, val fingerprint: String, val unpagedArray: Boolean) {
        override fun toString() = "StalkerSeriesPage(redacted)"
    }

    suspend fun seriesCategories(namespace: SeriesNamespace): List<VodCategory> =
        vodCategories(namespace.type)

    /** Exactly one wildcard page for the raw endpoint count. No metadata,
     * commands, media rows or extra category requests are retained. */
    suspend fun vodEndpointCount(namespace: SeriesNamespace): Long? {
        val js = try {
            authorized("get_ordered_list", mapOf("category" to "*", "genre" to "*",
                "fav" to "0", "sortby" to "added", "p" to "1"),
                limit = 2L * 1024 * 1024, type = namespace.type)
        } catch (e: ProviderException) {
            if (e.reason == ProviderFailure.UNSUPPORTED) return null
            throw e
        }
        val obj = js.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val total = obj.scalar("total_items")?.toLongOrNull()?.takeIf { it in 0..1_000_000L } ?: return null
        val data = vodRows(js, 1_000)
        val count = data.size().toLong()
        if (count > total || count == 0L && total > 0) return null
        val size = obj.scalar("max_page_items")?.toLongOrNull()?.takeIf { it in 1..1_000 }
        if (size != null && count != minOf(size, total)) return null
        val ids = HashSet<String>()
        for (value in data) {
            currentCoroutineContext().ensureActive()
            val id = value.takeIf { it.isJsonObject }?.asJsonObject?.scalar("id")?.let { clean(it, 128) }
                ?: return null
            if (!ids.add(id)) return null
        }
        return total
    }

    /** Root catalogue, season list, or episodes of ONE selected season.
     * Each call reads exactly one bounded portal response. No eager episode scan. */
    suspend fun seriesPage(namespace: SeriesNamespace, page: Int,
                           categoryId: String? = null, seriesId: String? = null,
                           seasonId: String? = null): SeriesPage {
        require(page in 1..12_000)
        require(categoryId == null || clean(categoryId, 128) == categoryId)
        require(seriesId == null || clean(seriesId, 128) == seriesId)
        require(seasonId == null || clean(seasonId, 128) == seasonId)
        require(seriesId == null || categoryId == null)
        require(seasonId == null || (seriesId != null && namespace == SeriesNamespace.MODERN))
        val params = linkedMapOf("p" to page.toString())
        if (seriesId == null) params.putAll(mapOf("category" to (categoryId ?: "*"),
            "genre" to "*", "fav" to "0", "sortby" to "added"))
        else {
            params["movie_id"] = seriesId
            if (namespace == SeriesNamespace.MODERN) {
                params["season_id"] = seasonId ?: "0"
                params["episode_id"] = "0"
            }
        }
        val js = authorized("get_ordered_list", params, limit = 2L * 1024 * 1024, type = namespace.type)
        val data = vodRows(js, 1_000)
        val obj = js.takeIf { it.isJsonObject }?.asJsonObject
        val total = if (obj?.has("total_items") == true)
            obj.scalar("total_items")?.toLongOrNull()?.takeIf { it in 0..1_000_000L } ?: incomplete()
        else null
        val size = if (obj?.has("max_page_items") == true)
            obj.scalar("max_page_items")?.toIntOrNull()?.takeIf { it in 1..1_000 } ?: incomplete()
        else null
        if (size != null && data.size() > size || total != null && data.size().toLong() > total)
            incomplete()
        if (total != null && size != null) {
            val offset = (page - 1L) * size
            if (data.size().toLong() != (total - offset).coerceIn(0L, size.toLong())) incomplete()
        } else if (page == 1 && data.size() == 0 && total != null && total > 0) incomplete()
        val metadata = vodMetadataReader(
            MetadataKind.TV.takeIf { seriesId == null || namespace == SeriesNamespace.LEGACY })
        val ids = HashSet<String>()
        val rows = ArrayList<SeriesRow>(data.size())
        fun number(raw: String?): Int? = raw?.toIntOrNull()?.takeIf { it in 1..100_000 }
        for (value in data) {
            currentCoroutineContext().ensureActive()
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val id = clean(row.scalar("id"), 128) ?: invalid()
            if (!ids.add(id)) incomplete()
            val flag = row.scalar("is_series")?.lowercase(java.util.Locale.ROOT)
            if (flag != null && flag !in setOf("0", "false", "no", "1", "true", "yes")) invalid()
            val array = row.get("series")?.takeIf { it.isJsonArray }?.asJsonArray
            if (array != null && array.size() > 1_000) incomplete()
            val numbers = array?.map { n ->
                number(n.takeIf { it.isJsonPrimitive }?.asString) ?: invalid()
            }.orEmpty()
            if (numbers.distinct().size != numbers.size) incomplete()
            val legacySeries = flag in setOf("1", "true", "yes") || numbers.isNotEmpty()
            if (namespace == SeriesNamespace.LEGACY && !legacySeries) continue
            // A legacy ID lookup must return the actual requested root record.
            if (namespace == SeriesNamespace.LEGACY && seriesId != null && id != seriesId) continue
            val title = clean(row.scalar("name"), 512) ?: clean(row.scalar("o_name"), 512)
            if (seriesId == null && title == null) invalid()
            rows.add(SeriesRow(id, title,
                clean(row.scalar("category_id"), 128)?.takeUnless { it == "*" || it == "0" }
                    ?: categoryId?.takeUnless { it == "*" || it == "0" },
                metadata(row), clean(row.scalar("cmd"), 8192),
                number(row.scalar("season_number")),
                number(row.scalar("episode_number")) ?: number(row.scalar("series_number")),
                numbers))
        }
        return SeriesPage(rows, data.size(), total, size,
            PlaylistIdentity.digest("stalker.series.page", *ids.sorted().toTypedArray()), js.isJsonArray)
    }

    /** A numbered legacy/season command supplies series=N. Individual modern
     * episode commands use an empty series parameter, never a guessed number. */
    suspend fun episodeStream(command: String, episodeNumber: Int? = null): PlayableStream {
        require(clean(command, 8192) == command)
        require(episodeNumber == null || episodeNumber in 1..100_000)
        return streamFrom(authorized("create_link", mapOf("cmd" to command,
            "series" to (episodeNumber?.toString() ?: ""), "forced_storage" to "undefined",
            "disable_ad" to "0", "download" to "0"), type = "vod"), allowBare = true)
    }

    /** Resolve at each playback attempt, with the same verified shared session.
     * Never fall back to the original command on portal failure. */
    suspend fun movieStream(movie: Movie): PlayableStream {
        return episodeStream(movie.command)
    }

    /** UTC day table, with explicit archive markers. Do not infer time zones
     * from local wall-clock strings or retention units. */
    class EpgEntry(val id: String, val startMs: Long, val endMs: Long, val title: String,
                   val description: String?, val archived: Boolean) {
        override fun toString() = "StalkerEpgEntry(redacted)"
    }

    suspend fun epgDay(channelId: String, date: String): List<EpgEntry> {
        require(clean(channelId, 128) == channelId && date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
        val result = ArrayList<EpgEntry>()
        val ids = HashSet<String>()
        var expected: Int? = null
        var stride: Int? = null
        for (page in 1..32) {
            currentCoroutineContext().ensureActive()
            val js = authorized("get_simple_data_table", mapOf("ch_id" to channelId,
                "date" to date, "p" to page.toString()), limit = 2L * 1024 * 1024, type = "epg")
            val obj = js.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val data = obj.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
            val total = obj.scalar("total_items")?.toIntOrNull()?.takeIf { it in 0..2000 }
                ?: if (obj.has("total_items")) incomplete() else null
            val size = obj.scalar("max_page_items")?.toIntOrNull()?.takeIf { it in 1..2000 }
                ?: if (obj.has("max_page_items")) incomplete() else null
            if (total != null && expected != null && total != expected ||
                size != null && stride != null && size != stride) incomplete()
            if (expected == null) expected = total
            if (stride == null) stride = size
            if (result.size + data.size() > 2000 ||
                expected?.let { result.size + data.size() > it } == true ||
                stride?.let { data.size() > it } == true) incomplete()
            for (value in data) {
                val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
                val entry = parseEpg(row, channelId)
                if (!ids.add(entry.id)) incomplete()
                result.add(entry)
            }
            if (expected != null && result.size == expected) return result
            if (data.size() == 0) {
                if (expected != null) incomplete()
                return result
            }
            if (expected != null && stride != null && data.size() != stride) incomplete()
        }
        incomplete()
    }

    private fun parseEpg(row: JsonObject, channelId: String): EpgEntry {
        if (row.has("ch_id") && row.scalar("ch_id") != channelId) invalid()
        val id = clean(row.scalar("id"), 256) ?: invalid()
        val start = row.scalar("start_timestamp")?.toLongOrNull()?.takeIf { it in 0..32_503_680_000L } ?: invalid()
        val end = row.scalar("stop_timestamp")?.toLongOrNull()?.takeIf { it in (start + 1)..32_503_680_000L } ?: invalid()
        val title = clean(row.scalar("name"), 512) ?: invalid()
        val description = row.scalar("descr")?.take(600)
        val archived = row.scalar("ch_id") == channelId && row.scalar("mark_archive").affirmative() &&
            id.matches(Regex("[A-Za-z0-9_-]{1,256}"))
        return EpgEntry(id, start * 1000L, end * 1000L, title, description, archived)
    }

    /** Short data is only a now/next hint, never a complete day. */
    suspend fun shortEpg(channelId: String): List<EpgEntry> {
        require(clean(channelId, 128) == channelId)
        val js = authorized("get_short_epg", mapOf("ch_id" to channelId, "size" to "10"), limit = 256L * 1024)
        val data = js.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
        if (data.size() > 32) incomplete()
        return data.map { value ->
            parseEpg(value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid(), channelId)
        }.distinctBy { Triple(it.id, it.startMs, it.endMs) }
    }

    /** Bounded source-wide forward EPG. Both documented data shapes occur in
     * portals. An omitted channel is a cache miss, not proof of no schedule. */
    suspend fun bulkEpg(): Map<String, List<EpgEntry>> {
        val js = authorized("get_epg_info", mapOf("period" to "6"), limit = 4L * 1024 * 1024)
        val data = js.takeIf { it.isJsonObject }?.asJsonObject?.get("data") ?: invalid()
        val rows = linkedMapOf<String, MutableList<EpgEntry>>()
        var count = 0
        fun add(channel: String, value: JsonElement) {
            if (++count > 4096 || clean(channel, 128) != channel) incomplete()
            val row = value.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            val entry = parseEpg(row, channel)
            rows.getOrPut(channel) { ArrayList() }.add(entry)
        }
        if (data.isJsonObject) {
            for ((channel, items) in data.asJsonObject.entrySet()) {
                currentCoroutineContext().ensureActive()
                if (!items.isJsonArray) invalid()
                for (value in items.asJsonArray) add(channel, value)
            }
        } else if (data.isJsonArray) {
            for (value in data.asJsonArray) {
                currentCoroutineContext().ensureActive()
                val channel = value.takeIf { it.isJsonObject }?.asJsonObject?.scalar("ch_id") ?: invalid()
                add(channel, value)
            }
        } else invalid()
        return rows
    }

    suspend fun archiveStream(programmeId: String): PlayableStream {
        require(programmeId.matches(Regex("[A-Za-z0-9_-]{1,256}")))
        return streamFrom(authorized("create_link", mapOf("cmd" to "auto /media/${programmeId}.mpg"),
            type = "tv_archive"))
    }

    private fun streamFrom(js: JsonElement, allowBare: Boolean = false): PlayableStream {
        val raw = js.takeIf { it.isJsonObject }?.asJsonObject?.scalar("cmd")
            ?: js.takeIf { allowBare && it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            ?: invalid()
        val url = raw.trim().split(Regex("\\s+")).lastOrNull()
            ?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() &&
                it.fragment == null && it.host !in setOf("localhost", "127.0.0.1", "::1", "0.0.0.0") }
            ?: invalid()
        return PlayableStream(url.toString(), if (saved.userAgent.isNotBlank())
            mapOf("User-Agent" to saved.userAgent) else emptyMap())
    }

    private fun clean(value: String?, limit: Int): String? = value?.trim()?.takeIf {
        it.isNotEmpty() && it != "null" && it.length <= limit && it.none(Char::isISOControl)
    }

    private fun checkOpen() {
        if (closed.get()) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    private suspend fun authenticate(): Session {
        // Once the portal variant is known, do not probe unrelated paths again.
        val variants = preferred?.let { listOf(it) } ?: endpoints
        for ((index, endpoint) in variants.withIndex()) {
            val reply = try {
                request(endpoint, "handshake", null, mapOf("token" to "", "prehash" to "0"))
            } catch (e: WrongEndpoint) {
                if (index == variants.lastIndex) invalid()
                continue
            }
            val obj = reply.takeIf { it.isJsonObject }?.asJsonObject ?: denied()
            val token = obj.scalar("token")?.takeIf {
                it.length in 1..8192 && it.all { c -> c.code in 33..126 }
            } ?: denied()
            val profile = request(endpoint, "get_profile", token, profileParams())
            verifyProfile(profile)
            if (saved.username.isNotEmpty()) {
                val auth = request(endpoint, "do_auth", token, mapOf(
                    "login" to saved.username, "password" to saved.password,
                    "device_id" to saved.deviceId, "device_id2" to saved.deviceId2))
                val accepted = auth.takeIf { it.isJsonObject }?.asJsonObject?.let {
                    it.scalar("auth").affirmative() || it.scalar("success").affirmative() ||
                        it.scalar("result").affirmative()
                } ?: auth.takeIf { it.isJsonPrimitive }?.asString.affirmative()
                if (!accepted) denied()
                verifyProfile(request(endpoint, "get_profile", token, profileParams()))
            }
            preferred = endpoint
            return Session(endpoint, token)
        }
        invalid()
    }

    private fun profileParams(): Map<String, String> = linkedMapOf(
        "hd" to "1", "num_banks" to "2", "stb_type" to "MAG250",
        "client_type" to "STB", "image_version" to "218", "video_out" to "hdmi",
        "auth_second_step" to "1", "hw_version" to "1.7-BD-00",
        "not_valid_token" to "0", "api_signature" to "262", "prehash" to "0"
    ).apply {
        if (saved.serial.isNotEmpty()) put("sn", saved.serial)
        if (saved.deviceId.isNotEmpty()) put("device_id", saved.deviceId)
        if (saved.deviceId2.isNotEmpty()) put("device_id2", saved.deviceId2)
        if (saved.signature.isNotEmpty()) put("signature", saved.signature)
        if (saved.serial.isNotEmpty() || saved.deviceId.isNotEmpty()) {
            put("metrics", JsonObject().apply {
                addProperty("mac", saved.mac); addProperty("sn", saved.serial)
                addProperty("type", "STB"); addProperty("model", "MAG250")
                addProperty("uid", saved.deviceId); addProperty("random", "")
            }.toString())
        }
    }

    private fun verifyProfile(value: JsonElement) {
        val p = value.takeIf { it.isJsonObject }?.asJsonObject ?: denied()
        if (p.size() == 0 || (p.has("auth") && !p.scalar("auth").affirmative()) ||
            p.scalar("blocked").affirmative() || p.scalar("not_valid_token").affirmative() ||
            p.scalar("error")?.let { it.isNotBlank() && it != "0" } == true ||
            (p.scalar("status") == "1" && p.scalar("id").isNullOrBlank())) denied()
        // An arbitrary nonempty object or an error message is not a verified profile.
        if (p.scalar("id").isNullOrBlank() && !p.scalar("auth").affirmative() &&
            !saved.mac.equals(p.scalar("mac"), ignoreCase = true)) denied()
    }

    private class WrongEndpoint : Exception()

    private suspend fun request(endpoint: HttpUrl, action: String, token: String?,
                                params: Map<String, String>, type: String = "stb",
                                limit: Long = 1_048_576L): JsonElement =
        suspendCancellableCoroutine { continuation ->
            checkOpen()
            val url = endpoint.newBuilder().addQueryParameter("type", type)
                .addQueryParameter("action", action).addQueryParameter("JsHttpRequest", "1-xml")
                .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(url)
                .header("Accept", "application/json")
                .header("User-Agent", saved.userAgent.ifBlank { "LunaTV" })
                .header("X-User-Agent", "Model: MAG250; Link: WiFi")
                .header("Cookie", "mac=" + saved.mac.replace(":", "%3A") +
                    if (type == "epg" || type == "tv_archive" || action == "get_epg_info" ||
                        action == "get_short_epg") "; timezone=UTC" else "")
                .header("Referer", saved.endpoint)
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .build()
            val call = HTTP.newCall(req)
            if (action == "get_all_channels") call.timeout().timeout(60, TimeUnit.SECONDS)
            calls.add(call)
            continuation.invokeOnCancellation { call.cancel(); calls.remove(call) }
            if (closed.get()) call.cancel()
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    calls.remove(call)
                    continuation.resumeWith(Result.failure(ProviderException(ProviderFailure.NETWORK)))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { r ->
                            when (r.code) {
                                401, 403 -> denied()
                                429 -> throw ProviderException(ProviderFailure.RATE_LIMIT)
                                408, in 500..599 -> if (r.code == 501 && action == "handshake") throw WrongEndpoint()
                                    else if (r.code == 501 && (action == "get_ordered_list" || action == "get_categories"))
                                        throw ProviderException(ProviderFailure.UNSUPPORTED)
                                    else throw ProviderException(ProviderFailure.NETWORK)
                                404, 405 -> if (action == "handshake") throw WrongEndpoint()
                                    else if (action == "get_ordered_list" || action == "get_categories") throw ProviderException(ProviderFailure.UNSUPPORTED)
                                    else invalid()
                                200 -> Unit
                                else -> invalid()
                            }
                            val source = r.body?.source() ?: invalid()
                            if (source.request(limit + 1L)) invalid()
                            val raw = source.readUtf8().trim().removePrefix("\uFEFF").trim()
                            if (authError(raw)) denied()
                            val root = try {
                                JsonReader(StringReader(raw)).use { reader ->
                                    reader.strictness = Strictness.STRICT
                                    val parsed = JsonParser.parseReader(reader)
                                    if (reader.peek() != JsonToken.END_DOCUMENT || !parsed.isJsonObject) invalid()
                                    parsed.asJsonObject
                                }
                            } catch (e: Exception) {
                                if (action == "handshake") throw WrongEndpoint()
                                invalid()
                            }
                            val js = root.get("js") ?: invalid()
                            if (authError(root.scalar("error")) ||
                                (js.isJsonObject && authError(js.asJsonObject.scalar("error"))) ||
                                (js.isJsonPrimitive && authError(js.asString))) denied()
                            if (js.isJsonNull) invalid()
                            js
                        }.let { Result.success(it) }
                    } catch (e: WrongEndpoint) { Result.failure(e) }
                      catch (e: ProviderException) { Result.failure(e) }
                      catch (_: IOException) { Result.failure(ProviderException(ProviderFailure.NETWORK)) }
                      catch (_: Exception) { Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE)) }
                    finally { calls.remove(call) }
                    continuation.resumeWith(result)
                }
            })
        }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            calls.forEach { it.cancel() }
            synchronized(movieLock) { movieCache.clear() }
        }
    }

    override fun toString() = "StalkerApi(redacted)"

    private fun JsonObject.scalar(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString
    private fun String?.affirmative() = this == "1" || this.equals("true", true)
    private fun authError(value: String?): Boolean = value?.trim()?.trimEnd('.')?.lowercase(java.util.Locale.ROOT) in
        setOf("authorization failed", "not authorized", "unauthorized", "invalid token", "token expired")
    private fun denied(): Nothing = throw ProviderException(ProviderFailure.AUTHENTICATION)
    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)
    private fun incomplete(): Nothing = throw ProviderException(ProviderFailure.INCOMPLETE)

    private companion object {
        val HTTP = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE).retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build()
    }
}

/** An explicit negative overrides duration. Unknown metadata stays unknown. */
internal fun stalkerArchiveHint(enabled: String?, duration: String?): Boolean? = when {
    enabled == "1" || enabled.equals("true", true) -> true
    enabled == "0" || enabled.equals("false", true) -> false
    (duration?.toLongOrNull() ?: 0L) > 0L -> true
    duration?.toLongOrNull() == 0L -> false
    else -> null
}
