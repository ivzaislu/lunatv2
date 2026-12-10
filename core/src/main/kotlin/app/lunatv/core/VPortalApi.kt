package app.lunatv.core

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class VPortalCategorySummaries(val movies: VodCategorySummary, val series: VodCategorySummary,
                                    val combined: VodCategorySummary = movies)

/** Internal cache payload version; not a provider content count. */
const val VPORTAL_CATEGORY_CLASSIFICATION_KEY = "vportal_classification"
const val VPORTAL_CATEGORY_CLASSIFICATION_VERSION = 4L

/** Adaptation of the owner's VPortal protocol for LunaTV Kotlin.
 * Uses the existing validated, decrypted connection once; no catalogue cache,
 * background worker, credentials in locators, or new runtime dependency. */
class VPortalApi(connection: Connection) : AutoCloseable {
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val calls = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()
    override fun close() { if (closed.compareAndSet(false, true)) calls.forEach { it.cancel() } }
    private fun checkOpen() { if (closed.get()) throw ProviderException(ProviderFailure.UNSUPPORTED) }
    private val saved = SourceInput.validate(SourceKind.VPORTAL, connection)

    /** One cheap root probe. Access verified does not mean catalogue imported. */
    suspend fun validateAccess() { catalogueResponse(read(JsonObject()), root = true) }

    /** A root probe plus at most one small sample per advertised category.
     * Root access failures throw; an incomplete category measurement is null.
     * Never follow catalogue continuations or persist sample titles/routes. */
    suspend fun categorySummaries(): VPortalCategorySummaries? {
        val root = catalogue(JsonObject().apply { addProperty("limit", 100) }, root = true)
        return try {
            kotlinx.coroutines.withTimeoutOrNull(30_000L) { summarizeCategories(root) }
        } catch (e: CancellationException) { throw e }
        catch (_: ProviderException) { null }
    }

    private suspend fun summarizeCategories(root: JsonObject): VPortalCategorySummaries {
        val rows = root.array("items") ?: invalid()
        val categories = rows.map { it.asJsonObject }.filterNot { it.text("type") in setOf("search", "filter") }
        if (categories.size > 100 || categories.any { it.text("type") != "category" } ||
            more(root))
            throw ProviderException(ProviderFailure.INCOMPLETE)
        val movies = ArrayList<VodCategory>()
        val series = ArrayList<VodCategory>()
        val allCategories = ArrayList<VodCategory>()
        val ids = HashSet<String>()
        val counts = ArrayList<Long?>()
        for (row in categories) {
            currentCoroutineContext().ensureActive()
            val title = row.text("title")?.takeIf { it.length <= 512 && it.none(Char::isISOControl) } ?: invalid()
            val route = checkedRoute(row.obj("request") ?: invalid()).apply { addProperty("limit", 10) }
            val id = identity(row, "")
            if (!ids.add(id)) invalid()
            val page = catalogue(route)
            val items = page.array("items")!!.map { it.asJsonObject }
            val content = items.filterNot { it.text("type") in setOf("search", "filter", "next") }
            if (content.any { it.text("type") !in setOf("stream", "multistream", "category") }) invalid()
            val advertised = reportedCount(row)
            val reported = reportedCount(page)
            val count = if (reported != null && advertised != null && reported != advertised) null
                else reported ?: advertised
            counts.add(count)
            val category = VodCategory(id, title, reportedCount = count)
            allCategories.add(category)
            val role = VPortalKinds.role(title, route)
            val classified = content.map { VPortalKinds.kind(it, role) }
            val hasMovies = MediaKind.MOVIE in classified
            val hasSeries = MediaKind.SERIES in classified
            val unknown = classified.any { it == null } || (content.isEmpty() && count != 0L)
            // Keep known dedicated sections separate, and genuinely mixed
            // sections in both when their sample contains both kinds.
            if (role != VPortalCategoryRole.SERIES && (hasMovies || unknown)) movies.add(category)
            if (role != VPortalCategoryRole.MOVIES && (hasSeries || unknown)) series.add(category)
        }
        val membership = if (counts.all { it != null }) counts.sumOf { it!! } else null
        return VPortalCategorySummaries(
            VodCategorySummary(movies, mapOf("vod" to explicitKindCount(root, listOf("movies_count", "movie_count", "film_count", "total_movies")),
                "vportal_memberships" to membership, VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION)),
            VodCategorySummary(series, mapOf("series" to explicitKindCount(root, listOf("series_count", "total_series")),
                "vportal_memberships" to membership, VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION)),
            VodCategorySummary(allCategories, mapOf("vportal_memberships" to membership,
                VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION)))
    }

    private fun more(data: JsonObject) = listOf("has_more", "hasMore").any { data.text(it) in setOf("true", "1") }
    private fun reportedCount(data: JsonObject): Long? =
        explicitKindCount(data, listOf("count", "total", "total_items", "total_count"))
    private fun explicitKindCount(data: JsonObject, names: List<String>): Long? {
        val values = names.filter(data::has).map { data.text(it)?.toLongOrNull()?.takeIf { n -> n in 0..1_000_000_000L } }
        return values.distinct().singleOrNull()
    }

    /** Single root/category/continuation request; route obtained from this provider.
     * Higher-level catalogue adapter will own cursor scope and category summaries. */
    internal suspend fun catalogue(route: JsonObject, root: Boolean = false): JsonObject =
        catalogueResponse(read(route), root)

    internal suspend fun inspectContainer(route: JsonObject): JsonObject = read(route, retryTransport = false)

    internal suspend fun search(query: String): JsonObject {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 256 && q.none { it.isISOControl() })
        return catalogue(JsonObject().apply {
            addProperty("cmd", "search"); addProperty("query", q); addProperty("limit", 100)
        })
    }

    /** Routing objects must not contain transport credentials or mutating commands.
     * The cabinet key is inserted only into the configured endpoint's POST. */
    internal fun checkedRoute(route: JsonObject): JsonObject {
        fun check(value: JsonElement, depth: Int) {
            if (depth > 32) invalid()
            when {
                value.isJsonObject -> value.asJsonObject.entrySet().forEach { (key, child) ->
                    if (key.equals("key", true) || key.equals("app", true)) invalid()
                    if (key.equals("cmd", true) && child.isJsonPrimitive &&
                        child.asString.lowercase(java.util.Locale.ROOT) in
                        setOf("delete", "remove", "set", "update", "create_link")) invalid()
                    check(child, depth + 1)
                }
                value.isJsonArray -> value.asJsonArray.forEach { check(it, depth + 1) }
                value.isJsonPrimitive && value.asJsonPrimitive.isString -> {
                    if (value.asString == saved.portalKey) invalid()
                }
            }
        }
        check(route, 0)
        if (route.toString().length > 32_768) invalid()
        return route.deepCopy()
    }

    /** Resolve at play time, including direct rows with expiring URLs.
     * No key or transport header is passed to the returned stream host. */
    internal suspend fun resolve(locator: PlaybackLocator): PlayableStream {
        val ref = parse(locator.opaque, 65_536)
        var row = if (ref.has("request")) read(ref.obj("request") ?: invalid(), retryTransport = false) else {
            val page = catalogueResponse(read(ref.obj("container") ?: invalid(), retryTransport = false), root = false)
            val items = page.array("items") ?: invalid()
            val id = ref.text("identity") ?: invalid()
            val category = ref.text("category").orEmpty()
            items.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
                .filter { it.text("type") == "stream" && identity(it, category) == id }
                .singleOrNull() ?: invalid()
        }
        if (row.text("type") == "multistream" && ref.has("movieTitle")) {
            val title = ref.text("movieTitle") ?: invalid()
            if (VPortalKinds.detailKind(row, title, ref.obj("request")) != MediaKind.MOVIE)
                throw ProviderException(ProviderFailure.UNSUPPORTED)
            // Use the same complete single-stream rule as catalogue opening.
            // Never select the first episode of a multi-item container.
            row = row.array("items")?.singleOrNull()?.asJsonObject ?: invalid()
            if (safeUrl(row.text("url")) == null && row.obj("variants") == null)
                row = read(row.obj("request") ?: invalid(), retryTransport = false)
        }
        val url = safeUrl(row.text("url")) ?: row.obj("variants")?.entrySet()
            ?.mapNotNull { (name, value) ->
                safeUrl(value.takeIf { it.isJsonPrimitive }?.asString)?.let { name to it }
            }?.sortedWith(compareByDescending<Pair<String, String>> {
                Regex("[0-9]+").find(it.first)?.value?.toIntOrNull() ?: 0
            }.thenBy { it.first })?.firstOrNull()?.second ?: invalid()
        return PlayableStream(url, refreshableLink = true)
    }

    internal fun identity(row: JsonObject, category: String): String {
        val id = row.text("id") ?: row.text("fid")
        val value = id?.let { "id:$it" } ?: row.obj("request")?.let { canonical(checkedRoute(it)) }
            ?: row.text("title") ?: invalid()
        return MessageDigest.getInstance("SHA-256").digest("$category/$value".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    internal fun movieLocator(row: JsonObject, container: JsonObject, category: String): PlaybackLocator {
        val request = row.obj("request")
        val ref = if (request != null) JsonObject().apply {
            add("request", checkedRoute(request))
            if (row.text("type") == "multistream") addProperty("movieTitle", row.text("title") ?: invalid())
        }
        else {
            if (safeUrl(row.text("url")) == null && row.obj("variants") == null) invalid()
            JsonObject().apply {
                add("container", checkedRoute(container))
                addProperty("identity", identity(row, category))
                addProperty("category", category)
            }
        }
        return PlaybackLocator(ref.toString())
    }

    internal fun artworkUrl(value: String?): String? =
        value?.takeIf { it.length <= 8192 }?.let { saved.endpoint.toHttpUrlOrNull()?.resolve(it)?.toString() }?.let(::safeUrl)
    internal fun canonicalRoute(route: JsonObject): String = canonical(checkedRoute(route))
    internal fun parseRoute(raw: String): JsonObject = checkedRoute(parse(raw, 32_768))

    private fun safeUrl(value: String?): String? = value?.toHttpUrlOrNull()?.takeIf {
        it.username.isEmpty() && it.password.isEmpty() && it.fragment == null
    }?.toString()

    private fun catalogueResponse(data: JsonObject, root: Boolean): JsonObject {
        val type = data.text("type")
        if (type !in setOf("videoportal", "category", "multistream") || (root && type != "videoportal")) invalid()
        if (data.text("truncated") in setOf("true", "1")) throw ProviderException(ProviderFailure.INCOMPLETE)
        val items = data.array("items") ?: invalid()
        if (items.size() > 5_000 || items.any { !it.isJsonObject }) invalid()
        return data
    }

    private class Retry(val reason: ProviderFailure, val afterMs: Long = 0L) : Exception()
    private suspend fun read(route: JsonObject, retryTransport: Boolean = true): JsonObject {
        val checked = checkedRoute(route)
        for (attempt in 0..2) {
            currentCoroutineContext().ensureActive()
            checkOpen()
            try { return request(checked).also { checkOpen() } }
            catch (e: CancellationException) { throw e }
            catch (e: Retry) {
                if (!retryTransport || attempt == 2 || e.afterMs > 60_000L) throw ProviderException(e.reason)
                delay(maxOf(if (attempt == 0) 500L else 1500L, e.afterMs))
            }
        }
        error("Unreachable")
    }

    private suspend fun request(route: JsonObject): JsonObject = suspendCancellableCoroutine { continuation ->
        val body = route.deepCopy().apply { addProperty("app", "LunaTV"); addProperty("key", saved.portalKey) }
        val req = Request.Builder().url(saved.endpoint)
            .header("User-Agent", "LunaTV").header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val call = HTTP.newCall(req)
        calls.add(call)
        continuation.invokeOnCancellation { call.cancel(); calls.remove(call) }
        if (closed.get()) call.cancel()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                calls.remove(call)
                if (continuation.isActive) continuation.resumeWith(Result.failure(Retry(ProviderFailure.NETWORK)))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        val code = it.code
                        when {
                            code == 401 || code == 403 -> throw ProviderException(ProviderFailure.AUTHENTICATION)
                            code == 429 -> {
                                // Do not guess HTTP-date retry delays or repeatedly hit a rate limit.
                                throw ProviderException(ProviderFailure.RATE_LIMIT, allowAutomaticRetry = false)
                            }
                            code == 408 || code in 500..599 -> {
                                if (it.header("Retry-After") != null)
                                    throw ProviderException(ProviderFailure.NETWORK, allowAutomaticRetry = false)
                                throw Retry(ProviderFailure.NETWORK)
                            }
                            code in 300..399 -> throw ProviderException(ProviderFailure.UNSUPPORTED)
                            !it.isSuccessful -> invalid()
                        }
                        val reader = it.body?.charStream() ?: invalid()
                        val text = StringBuilder()
                        val buffer = CharArray(8192)
                        while (true) {
                            if (!continuation.isActive) throw CancellationException()
                            val n = reader.read(buffer)
                            if (n < 0) break
                            if (text.length + n > MAX_RESPONSE) invalid()
                            text.append(buffer, 0, n)
                        }
                        val data = parse(text.toString(), MAX_RESPONSE)
                        if (data.text("type") == "error") invalid()
                        Result.success(data)
                    }
                } catch (e: CancellationException) { Result.failure(e) }
                  catch (e: ProviderException) { Result.failure(e) }
                  catch (e: Retry) { Result.failure(e) }
                  catch (_: IOException) { Result.failure(Retry(ProviderFailure.NETWORK)) }
                  catch (_: Exception) { Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE)) }
                calls.remove(call)
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

    override fun toString() = "VPortalApi(redacted)"

    private companion object {
        const val MAX_RESPONSE = 8 * 1024 * 1024
        val HTTP = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build()
        val GSON = Gson()
        fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        fun JsonObject.text(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
        fun JsonObject.obj(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
        fun JsonObject.array(name: String): JsonArray? = get(name)?.takeIf { it.isJsonArray }?.asJsonArray
        fun parse(text: String, limit: Int): JsonObject {
            if (text.length > limit) invalid()
            return try {
                JsonReader(StringReader(text)).use { reader ->
                    reader.strictness = Strictness.STRICT
                    val value = JsonParser.parseReader(reader)
                    if (reader.peek() != JsonToken.END_DOCUMENT || !value.isJsonObject) invalid()
                    value.asJsonObject
                }
            } catch (_: Exception) { invalid() }
        }
        fun canonical(value: JsonElement): String = when {
            value.isJsonObject -> value.asJsonObject.entrySet().sortedBy { it.key }.joinToString(",", "{", "}") {
                GSON.toJson(it.key) + ":" + canonical(it.value)
            }
            value.isJsonArray -> value.asJsonArray.joinToString(",", "[", "]") { canonical(it) }
            else -> value.toString()
        }
    }
}
