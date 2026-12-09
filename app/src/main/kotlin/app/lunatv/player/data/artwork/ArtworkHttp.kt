package app.lunatv.player.data.artwork

import app.lunatv.core.ArtworkPolicy
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Isolated transport: no provider session, headers, cookie jar or persistent HTTP cache.
 * Live picons may use a CDN redirect; validate each hop instead of enabling
 * automatic redirects for every artwork request. */
internal class ArtworkHttp {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).build()

    private sealed interface Reply {
        data class Image(val bytes: ByteArray) : Reply
        data class Redirect(val location: String) : Reply
    }

    suspend fun fetch(raw: String, channelLogo: Boolean = false): ByteArray? {
        var url = ArtworkPolicy.url(raw)?.toHttpUrlOrNull() ?: return null
        // Bound the entire chain, not each hop independently.
        return withTimeoutOrNull(12_000L) {
            val visited = hashSetOf<String>()
            repeat(if (channelLogo) 4 else 1) {
                if (!visited.add(url.toString())) return@withTimeoutOrNull null
                when (val reply = request(url.toString(), channelLogo)) {
                    is Reply.Image -> return@withTimeoutOrNull reply.bytes
                    is Reply.Redirect -> {
                        if (!channelLogo) return@withTimeoutOrNull null
                        val resolved = url.resolve(reply.location) ?: return@withTimeoutOrNull null
                        val next = ArtworkPolicy.url(resolved.toString())?.toHttpUrlOrNull()
                            ?: return@withTimeoutOrNull null
                        if (url.isHttps && !next.isHttps) return@withTimeoutOrNull null
                        url = next
                    }
                    null -> return@withTimeoutOrNull null
                }
            }
            null
        }
    }

    private suspend fun request(url: String, channelLogo: Boolean): Reply? =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(Request.Builder().url(url)
                .header("Accept", "image/png,image/jpeg,image/webp,image/gif").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val reply = try {
                        response.use { r ->
                            if (channelLogo && r.code in redirectCodes) {
                                r.header("Location")?.takeIf { it.length <= 8192 &&
                                    it.none(Char::isISOControl) }?.let { Reply.Redirect(it) }
                            } else {
                                val body = r.body
                                val type = body?.contentType()?.let { "${it.type}/${it.subtype}" }
                                // Picon CDNs sometimes serve valid raster files as x-png,
                                // binary/octet-stream or text/plain. BitmapFactory still
                                // validates the format and dimensions before publishing.
                                val validType = type == null || type in supportedTypes ||
                                    (channelLogo && type in logoTypes)
                                if (r.code != 200 || body == null || !validType ||
                                    body.contentLength() > ArtworkPolicy.MAX_BYTES) null
                                else {
                                    val output = ByteArrayOutputStream()
                                    val buffer = ByteArray(8192)
                                    val input = body.byteStream()
                                    var total = 0
                                    while (continuation.isActive) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        if (total > ArtworkPolicy.MAX_BYTES) break
                                        output.write(buffer, 0, count)
                                    }
                                    if (!continuation.isActive || total !in 1..ArtworkPolicy.MAX_BYTES) null
                                    else Reply.Image(output.toByteArray())
                                }
                            }
                        }
                    } catch (_: Exception) { null }
                    if (continuation.isActive) continuation.resume(reply)
                }
            })
        }

    private companion object {
        val redirectCodes = setOf(301, 302, 303, 307, 308)
        val supportedTypes = setOf("image/png", "image/jpeg", "image/webp", "image/gif", "application/octet-stream")
        val logoTypes = setOf("image/x-png", "image/jpg", "image/pjpeg", "binary/octet-stream",
            "application/binary", "text/plain")
    }
}
