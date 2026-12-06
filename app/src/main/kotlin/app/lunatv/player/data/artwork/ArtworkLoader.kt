package app.lunatv.player.data.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.lunatv.core.ArtworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Process-local, source-scoped bitmap cache. No files or provider credentials are written. */
internal class ArtworkLoader(private val http: ArtworkHttp = ArtworkHttp()) {
    private data class Cached(val bitmap: Bitmap, val createdAt: Long)
    private val cache = object : LruCache<String, Cached>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Cached) = value.bitmap.allocationByteCount
    }
    private val permits = Semaphore(3)

    private fun cached(key: String): Bitmap? {
        val entry = cache.get(key) ?: return null
        if (SystemClock.elapsedRealtime() - entry.createdAt < 15 * 60 * 1000L) return entry.bitmap
        cache.remove(key)
        return null
    }

    suspend fun load(scope: String, candidates: List<String?>, maxSide: Int): Bitmap? {
        require(maxSide in 32..1024)
        for (url in candidates.mapNotNull(ArtworkPolicy::url).distinct()) {
            val key = ArtworkPolicy.cacheKey(scope, url, maxSide)
            cached(key)?.let { return it }
            val bitmap = permits.withPermit {
                cached(key) ?: run {
                    val bytes = http.fetch(url)
                    val decoded = bytes?.let { withContext(Dispatchers.IO) { decode(it, maxSide) } }
                    currentCoroutineContext().ensureActive()
                    if (decoded != null) cache.put(key, Cached(decoded, SystemClock.elapsedRealtime()))
                    decoded
                }
            }
            if (bitmap != null) return bitmap
        }
        return null
    }

    private fun decode(bytes: ByteArray, maxSide: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = ArtworkPolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        if (sample == null || bounds.outMimeType !in setOf("image/png", "image/jpeg", "image/webp", "image/gif")) null
        else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })?.takeIf { it.width <= maxSide && it.height <= maxSide }
    } catch (_: Exception) { null }
}
