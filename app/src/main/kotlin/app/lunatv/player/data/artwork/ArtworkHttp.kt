package app.lunatv.player.data.artwork

import app.lunatv.core.ArtworkPolicy
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Isolated transport: no provider session, headers, cookie jar, persistent HTTP cache or redirects. */
internal class ArtworkHttp {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).build()

    suspend fun fetch(raw: String): ByteArray? {
        val url = ArtworkPolicy.url(raw) ?: return null
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(Request.Builder().url(url)
                .header("Accept", "image/png,image/jpeg,image/webp,image/gif").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val bytes = try {
                        response.use { r ->
                            val body = r.body
                            val type = body?.contentType()?.let { "${it.type}/${it.subtype}" }
                            if (r.code != 200 || body == null ||
                                (type != null && type !in supportedTypes) ||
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
                                else output.toByteArray()
                            }
                        }
                    } catch (_: Exception) { null }
                    if (continuation.isActive) continuation.resume(bytes)
                }
            })
        }
    }

    private companion object {
        val supportedTypes = setOf("image/png", "image/jpeg", "image/webp", "image/gif", "application/octet-stream")
    }
}
