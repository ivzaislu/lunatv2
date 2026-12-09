package app.lunatv.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class TmdbStatus {
    NOT_CHECKED, CHECKING, DISABLED, NO_TOKEN, CONNECTED, FOUND, NO_ID, NO_MATCH, AUTH_ERROR, NETWORK_ERROR, RATE_LIMIT, INVALID_RESPONSE, STORAGE_ERROR
}

data class TmdbLookup(val status: TmdbStatus, val metadata: VodMetadata? = null)

private fun ProviderFailure.tmdbStatus() = when (this) {
    ProviderFailure.AUTHENTICATION -> TmdbStatus.AUTH_ERROR
    ProviderFailure.NETWORK -> TmdbStatus.NETWORK_ERROR
    ProviderFailure.RATE_LIMIT -> TmdbStatus.RATE_LIMIT
    else -> TmdbStatus.INVALID_RESPONSE
}

/** Optional description-only adapter. Explicit typed IDs take precedence.
 * When IDs are absent, send only a cleaned title and year to TMDB; never IPTV
 * connection data, source IDs, playback URLs or credentials. */
class TmdbMetadataRepository internal constructor(
    private val token: String,
    private val base: HttpUrl,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) : VodMetadataRepository {
    constructor(readAccessToken: String) : this(readAccessToken.trim(),
        "https://api.themoviedb.org/3/".toHttpUrl())

    init {
        require(token.length in 1..8192 && token.all { it.code in 33..126 })
        require(base.username.isEmpty() && base.password.isEmpty() && base.query == null && base.fragment == null)
    }

    private data class Key(val kind: MetadataKind, val tmdb: Long?, val imdb: String?,
                           val language: String, val search: TmdbTitleQuery?)
    private data class Cached(val metadata: VodMetadata?, val expires: Long)
    private val lock = Mutex()
    private val cache = LinkedHashMap<Key, Cached>(128, .75f, true)
    private var blockedUntil = Long.MIN_VALUE
    private var blockedStatus = TmdbStatus.NETWORK_ERROR

    suspend fun checkConnection(): TmdbStatus = lock.withLock {
        try {
            val configuration = get(listOf("configuration"), emptyMap())
            if (configuration?.obj("images")?.text("secure_base_url", 512) == null)
                TmdbStatus.INVALID_RESPONSE
            else {
                blockedUntil = Long.MIN_VALUE
                TmdbStatus.CONNECTED
            }
        } catch (e: ProviderException) {
            e.reason.tmdbStatus()
        }
    }

    override suspend fun find(item: VodItem, locale: String): VodMetadata? = lookup(item, locale).metadata

    suspend fun lookup(item: VodItem, locale: String): TmdbLookup {
        val expected = when (item.key.kind) {
            MediaKind.MOVIE -> MetadataKind.MOVIE
            MediaKind.SERIES -> MetadataKind.TV
            else -> return TmdbLookup(TmdbStatus.NO_ID)
        }
        val ids = item.providerMetadata.externalIds
        if (ids != null && ids.kind != expected) return TmdbLookup(TmdbStatus.NO_ID)
        val tmdb = ids?.tmdbId?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
        val imdb = ids?.imdbId?.takeIf { IMDB.matches(it) }
        val search = if (tmdb == null && imdb == null && ids == null)
            TmdbTitleQuery.from(item) else null
        if (tmdb == null && imdb == null && search == null) return TmdbLookup(TmdbStatus.NO_ID)
        val parsed = Locale.forLanguageTag(locale)
        val language = parsed.language.takeIf { it.matches(Regex("[a-z]{2,3}")) }?.let {
            if (parsed.country.matches(Regex("[A-Z]{2}"))) "$it-${parsed.country}" else it
        } ?: "en-US"
        val key = Key(expected, tmdb, imdb, language, search)
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            val now = clock()
            cache.entries.removeAll { now >= it.value.expires }
            cache[key]?.let {
                return@withLock TmdbLookup(if (it.metadata == null) TmdbStatus.NO_MATCH else TmdbStatus.FOUND, it.metadata)
            }
            if (now < blockedUntil) return@withLock TmdbLookup(blockedStatus)
            val result = try {
                val id = tmdb ?: imdb?.let { lookup(it, expected, language) }
                    ?: search?.let { searchId(it, expected, language) }
                val metadata = id?.let { details(it, expected, language) }
                // Validate details again after a title search, not just the search result.
                if (search != null && metadata != null &&
                    !search.matches(metadata.title, metadata.originalTitle, metadata.year)) null
                else metadata
            } catch (e: ProviderException) {
                // Optional enrichment must not stop provider browsing/playback.
                // Do not cache transport/auth errors as permanent no-match.
                blockedUntil = clock() + when (e.reason) {
                    ProviderFailure.AUTHENTICATION -> 300_000L
                    ProviderFailure.RATE_LIMIT -> 120_000L
                    else -> 30_000L
                }
                blockedStatus = e.reason.tmdbStatus()
                return@withLock TmdbLookup(blockedStatus)
            }
            currentCoroutineContext().ensureActive()
            cache[key] = Cached(result, clock() + CACHE_TTL_MS)
            while (cache.size > 128) cache.remove(cache.keys.first())
            TmdbLookup(if (result == null) TmdbStatus.NO_MATCH else TmdbStatus.FOUND, result)
        }
    }

    private suspend fun lookup(imdb: String, kind: MetadataKind, language: String): Long? {
        val data = get(listOf("find", imdb), mapOf("external_source" to "imdb_id", "language" to language)) ?: return null
        val entries = data.array(if (kind == MetadataKind.MOVIE) "movie_results" else "tv_results") ?: return null
        if (entries.size() != 1) return null
        return entries[0].takeIf { it.isJsonObject }?.asJsonObject?.long("id")
            ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
    }

    private suspend fun searchId(search: TmdbTitleQuery, kind: MetadataKind, language: String): Long? {
        val movie = kind == MetadataKind.MOVIE
        val data = get(listOf("search", if (movie) "movie" else "tv"), mapOf(
            "query" to search.title, "language" to language, "include_adult" to "false",
            (if (movie) "primary_release_year" else "first_air_date_year") to search.year.toString(),
            "page" to "1")) ?: return null
        // Never pick the first/popular hit, nor claim uniqueness with unseen pages.
        val entries = data.array("results") ?: throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        val pages = data.long("total_pages") ?: throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        if (pages != 1L || data.long("total_results") != entries.size().toLong() || entries.size() > 20) return null
        val matches = entries.mapNotNull { value ->
            val row = value.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw ProviderException(ProviderFailure.INVALID_RESPONSE)
            val year = row.text(if (movie) "release_date" else "first_air_date", 32)?.take(4)?.toIntOrNull()
            if (!search.matches(row.text(if (movie) "title" else "name", 512),
                    row.text(if (movie) "original_title" else "original_name", 512), year)) null
            else row.long("id")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
                ?: throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        }.distinct()
        return matches.singleOrNull()
    }

    private suspend fun details(id: Long, kind: MetadataKind, language: String): VodMetadata? {
        val movie = kind == MetadataKind.MOVIE
        val data = get(listOf(if (movie) "movie" else "tv", id.toString()),
            mapOf("language" to language, "append_to_response" to "credits,videos")) ?: return null
        if (data.long("id") != id) throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        fun names(owner: JsonObject?, field: String, count: Int): List<String> =
            owner?.array(field)?.asSequence()?.take(100)?.mapNotNull { row ->
                row.takeIf { it.isJsonObject }?.asJsonObject?.text("name", 128)
            }?.distinct()?.take(count)?.toList().orEmpty()
        return VodMetadata(
            title = data.text(if (movie) "title" else "name", 512),
            originalTitle = data.text(if (movie) "original_title" else "original_name", 512),
            overview = data.text("overview", 8192),
            year = data.text(if (movie) "release_date" else "first_air_date", 32)?.take(4)
                ?.toIntOrNull()?.takeIf { it in 1800..2200 },
            runtimeMinutes = if (movie) data.long("runtime")?.takeIf { it in 1..1440 }?.toInt()
                else null,
            poster = image(data.text("poster_path", 256), "w500"),
            backdrop = image(data.text("backdrop_path", 256), "w780"),
            genres = names(data, "genres", 20),
            rating = data.number("vote_average")?.takeIf { it.isFinite() && it in 0.0..10.0 &&
                (data.long("vote_count") ?: 0L) > 0L },
            cast = names(data.obj("credits"), "cast", 30),
            directors = data.obj("credits")?.array("crew")?.asSequence()?.take(500)
                ?.mapNotNull { it.takeIf { row -> row.isJsonObject }?.asJsonObject }
                ?.filter { it.text("job", 80) == "Director" }
                ?.mapNotNull { it.text("name", 128) }?.distinct()?.take(10)?.toList().orEmpty(),
            trailerYoutubeId = data.obj("videos")?.array("results")?.asSequence()?.take(100)
                ?.mapNotNull { it.takeIf { row -> row.isJsonObject }?.asJsonObject }
                ?.filter { it.text("site", 32) == "YouTube" && it.text("type", 32) == "Trailer" }
                ?.mapNotNull { row ->
                    val key = row.text("key", 32)?.takeIf(::isYoutubeTrailerId) ?: return@mapNotNull null
                    val official = row.get("official")?.let { it.isJsonPrimitive &&
                        it.asJsonPrimitive.isBoolean && it.asBoolean } == true
                    key to official
                }?.sortedByDescending { it.second }?.firstOrNull()?.first,
            externalIds = ExternalMediaIds(kind, id)
        )
    }

    private fun image(path: String?, size: String): String? =
        path?.takeIf { IMAGE.matches(it) }?.let { "https://image.tmdb.org/t/p/$size$it" }

    private suspend fun get(parts: List<String>, query: Map<String, String>): JsonObject? =
        suspendCancellableCoroutine { continuation ->
            val url = base.newBuilder().apply {
                parts.forEach { addPathSegment(it) }
                query.forEach { (key, value) -> addQueryParameter(key, value) }
                if (isApiKey(token)) addQueryParameter("api_key", token)
            }.build()
            val request = Request.Builder().url(url).apply {
                if (!isApiKey(token)) header("Authorization", "Bearer $token")
            }.header("Accept", "application/json").build()
            val call = HTTP.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(ProviderException(ProviderFailure.NETWORK)))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            when (it.code) {
                                404 -> null
                                401, 403 -> throw ProviderException(ProviderFailure.AUTHENTICATION)
                                429 -> throw ProviderException(ProviderFailure.RATE_LIMIT)
                                408, in 500..599 -> throw ProviderException(ProviderFailure.NETWORK)
                                200 -> {
                                    val source = it.body?.source() ?: invalid()
                                    if (source.request(1_048_577L)) invalid()
                                    JsonReader(StringReader(source.readUtf8())).use { reader ->
                                        reader.strictness = Strictness.STRICT
                                        val value = JsonParser.parseReader(reader)
                                        if (reader.peek() != JsonToken.END_DOCUMENT || !value.isJsonObject) invalid()
                                        value.asJsonObject
                                    }
                                }
                                else -> invalid()
                            }
                        }.let { Result.success(it) }
                    } catch (e: ProviderException) {
                        Result.failure(e)
                    } catch (_: IOException) {
                        Result.failure(ProviderException(ProviderFailure.NETWORK))
                    } catch (_: Exception) {
                        Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE))
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)
    private fun JsonObject.obj(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.array(name: String) = get(name)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.text(name: String, max: Int): String? = get(name)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
        ?.takeIf { it.isNotEmpty() && it.length <= max && it.none { c -> c.isISOControl() && c !in "\n\r\t" } }
    private fun JsonObject.long(name: String): Long? = get(name)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()
    private fun JsonObject.number(name: String): Double? = get(name)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toDoubleOrNull()

    override fun toString() = "TmdbMetadataRepository(redacted)"

    companion object {
        fun isYoutubeTrailerId(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_-]{11}"))
        private const val CACHE_TTL_MS = 600_000L
        private val API_KEY = Regex("[0-9a-fA-F]{32}")
        private val READ_TOKEN = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
        fun isApiKey(value: String) = API_KEY.matches(value)
        fun isCompleteCredential(value: String) = value.length <= 8192 &&
            (isApiKey(value) || READ_TOKEN.matches(value))
        private val IMDB = Regex("tt[0-9]{7,12}")
        private val IMAGE = Regex("/[A-Za-z0-9_-]{1,200}\\.(jpg|jpeg|png|webp)")
        private val HTTP = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build()
    }
}
