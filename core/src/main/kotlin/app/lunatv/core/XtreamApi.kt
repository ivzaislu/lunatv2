package app.lunatv.core

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** No remote account credentials or server-supplied URLs escape this client. */
class XtreamApi(connection: Connection) {
    private val saved = SourceInput.validate(SourceKind.XTREAM, connection)
    private val api: HttpUrl = saved.endpoint.toHttpUrlOrNull()!!.let { url ->
        require(url.query == null) { "Use the server address without query parameters" }
        val builder = url.newBuilder()
        when (url.pathSegments.last()) {
            "player_api.php" -> Unit
            "get.php", "" -> builder.setPathSegment(url.pathSegments.lastIndex, "player_api.php")
            else -> builder.addPathSegment("player_api.php")
        }
        builder.build()
    }

    init { require(saved.userAgent.all { it.code in 32..126 }) }

    class Access(val allowedFormats: Set<String>) {
        override fun toString() = "XtreamAccess(redacted)"
    }

    suspend fun validateAccess(): Access = request(null) { reader ->
        var access: Access? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "user_info" -> {
                    if (access != null) invalid()
                    access = readAccess(reader)
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        access ?: invalid()
    }

    suspend fun categories(kind: MediaKind): List<Category> {
        val action = when (kind) {
            MediaKind.LIVE -> "get_live_categories"
            MediaKind.MOVIE -> "get_vod_categories"
            MediaKind.SERIES -> "get_series_categories"
            MediaKind.EPISODE -> throw ProviderException(ProviderFailure.UNSUPPORTED)
        }
        return request(action) { reader ->
            val rows = LinkedHashMap<String, Category>()
            reader.beginArray()
            while (reader.hasNext()) {
                if (rows.size >= MAX_CATEGORIES) invalid()
                var id: String? = null
                var name: String? = null
                var parent: String? = null
                reader.beginObject()
                while (reader.hasNext()) when (reader.nextName()) {
                    "category_id" -> id = scalar(reader)
                    "category_name" -> name = scalar(reader)
                    "parent_id" -> parent = scalar(reader)
                    else -> reader.skipValue()
                }
                reader.endObject()
                val categoryId = validId(id) ?: invalid()
                val title = name?.trim()?.takeIf {
                    it.isNotEmpty() && it.length <= 512 && it.none(Char::isISOControl)
                } ?: invalid()
                val parentId = parent?.takeUnless { it.isBlank() || it == "0" }?.let { validId(it) ?: invalid() }
                val category = Category(categoryId, title, parentId)
                if (rows.put(categoryId, category) != null) invalid()
            }
            reader.endArray()
            rows.values.toList()
        }
    }

    private fun readAccess(reader: JsonReader): Access {
        var auth: String? = null
        var status: String? = null
        val formats = linkedSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) when (reader.nextName()) {
            "auth" -> auth = scalar(reader)
            "status" -> status = scalar(reader)
            "allowed_output_formats" -> {
                if (reader.peek() == JsonToken.NULL) reader.nextNull()
                else {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val value = scalar(reader)
                        if (value == "ts" || value == "m3u8") formats.add(value)
                    }
                    reader.endArray()
                }
            }
            else -> reader.skipValue()
        }
        reader.endObject()
        when (auth) {
            "0", "false" -> throw ProviderException(ProviderFailure.AUTHENTICATION)
            "1", "true" -> Unit
            else -> invalid()
        }
        if (status != null && !status.equals("Active", ignoreCase = true))
            throw ProviderException(ProviderFailure.AUTHENTICATION)
        return Access(formats.toSet())
    }

    private fun scalar(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
        JsonToken.NULL -> { reader.nextNull(); null }
        else -> invalid()
    }

    private fun validId(value: String?) = value?.takeIf { it.matches(ID) }
    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)

    private suspend fun <T> request(action: String?, parse: (JsonReader) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val url = api.newBuilder()
                .addQueryParameter("username", saved.username)
                .addQueryParameter("password", saved.password)
                .apply { if (action != null) addQueryParameter("action", action) }
                .build()
            val request = Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", saved.userAgent.ifBlank { "LunaTV" }).build()
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(ProviderException(ProviderFailure.NETWORK))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            when (it.code) {
                                401, 403 -> throw ProviderException(ProviderFailure.AUTHENTICATION)
                                429 -> throw ProviderException(ProviderFailure.RATE_LIMIT)
                                408, in 500..599 -> throw ProviderException(ProviderFailure.NETWORK)
                                200 -> Unit
                                else -> invalid()
                            }
                            val body = it.body ?: invalid()
                            val source = body.source()
                            if (source.request(MAX_BYTES + 1L)) invalid()
                            JsonReader(StringReader(source.readUtf8())).use { reader ->
                                reader.strictness = Strictness.STRICT
                                val value = parse(reader)
                                if (reader.peek() != JsonToken.END_DOCUMENT) invalid()
                                value
                            }
                        }.let { Result.success(it) }
                    } catch (e: ProviderException) {
                        Result.failure(e)
                    } catch (_: com.google.gson.stream.MalformedJsonException) {
                        Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE))
                    } catch (_: java.io.EOFException) {
                        Result.failure(ProviderException(ProviderFailure.INCOMPLETE))
                    } catch (_: IOException) {
                        Result.failure(ProviderException(ProviderFailure.NETWORK))
                    } catch (_: Exception) {
                        Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE))
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    override fun toString() = "XtreamApi(redacted)"

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        private const val MAX_CATEGORIES = 10_000
        private val ID = Regex("[0-9]{1,32}")
        // Query credentials must never be forwarded to a redirected endpoint.
        private val http = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS).build()
    }
}
