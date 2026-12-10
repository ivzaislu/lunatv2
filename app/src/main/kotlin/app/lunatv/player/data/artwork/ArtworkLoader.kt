package app.lunatv.player.data.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.lunatv.core.ArtworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Bounded decoded RAM cache backed by optional private compressed raster storage. */
internal class ArtworkLoader(private val http: ArtworkHttp = ArtworkHttp(),
                             private val disk: ArtworkDiskCache? = null,
                             ramBytes: Int = 16 * 1024 * 1024,
                             private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private data class Cached(val bitmap: Bitmap, val createdAt: Long, val ttlMs: Long)
    private val cache = object : LruCache<String, Cached>(ramBytes) {
        override fun sizeOf(key: String, value: Cached) = value.bitmap.allocationByteCount
    }
    val diagnostics = ArtworkDiagnostics()
    private val diskHits = java.util.concurrent.atomic.AtomicLong()
    private val networkRequests = java.util.concurrent.atomic.AtomicLong()
    fun cacheUsage(): ArtworkCacheUsage {
        val usage = disk?.usage()
        return ArtworkCacheUsage(cache.size(), cache.maxSize(), usage?.bytes ?: 0L,
            usage?.maxBytes ?: 0L, diskHits.get(), networkRequests.get())
    }
    fun trimMemory() { cache.evictAll(); misses.evictAll() }
    private val networkPermits = Semaphore(3)
    // Slow network misses must not occupy the slots needed for cached images.
    private val localPermits = Semaphore(2)
    // Independent stripes: even a hash collision with a slow HTTP request
    // must not delay a cached image. Same-key work is still coalesced per phase.
    private val localStripes = Array(64) { Mutex() }
    private val networkStripes = Array(64) { Mutex() }
    private val misses = LruCache<String, Long>(512)

    // The disk identity already excludes the generation for live logos.
    // Reuse the same decoded bitmap and in-flight request after a reimport.
    private fun imageScope(scope: String): String =
        if (scope.startsWith("live:") && scope.count { it == ':' } >= 2)
            scope.substringBeforeLast(':') else scope

    private fun recentMiss(key: String): Boolean {
        val at = misses.get(key) ?: return false
        val age = nowMs() - at
        if (age in 0L until 30_000L) return true
        misses.remove(key)
        return false
    }

    private fun cached(key: String, ttlMs: Long): Bitmap? {
        val entry = cache.get(key) ?: return null
        if (nowMs() - entry.createdAt in 0L until minOf(ttlMs, entry.ttlMs)) return entry.bitmap
        cache.remove(key)
        return null
    }

    /** Only a completed failed fetch/decode qualifies; cancelled or timed-out
     * warm-up does not mark a URL broken. Scope and decode size must match.
     */
    fun knownUnavailable(scope: String, raw: String?, maxSide: Int): Boolean {
        val url = ArtworkPolicy.url(raw) ?: return false
        val key = ArtworkPolicy.cacheKey(imageScope(scope), url, maxSide)
        return cached(key, ArtworkPolicy.cacheTtlMs(url)) == null && recentMiss(key)
    }

    /** Synchronous RAM hit: re-entering an already decoded card needs no blank frame. */
    fun cachedCandidate(scope: String, candidates: List<String?>, maxSide: Int): Bitmap? {
        // A cached lower-priority image is not the final choice while the preferred
        // URL is still unknown. Otherwise it flashes before a successful upgrade.
        for (url in candidates.mapNotNull(ArtworkPolicy::url).distinct()) {
            val key = ArtworkPolicy.cacheKey(imageScope(scope), url, maxSide)
            cached(key, ArtworkPolicy.cacheTtlMs(url))?.let { return it }
            if (!recentMiss(key)) return null
        }
        return null
    }

    suspend fun load(scope: String, candidates: List<String?>, maxSide: Int,
                     channelLogo: Boolean = false, cacheOnly: Boolean = false): Bitmap? {
        require(maxSide in 32..1024)
        val origin = if (!channelLogo) null else if (scope == "epg-live") LogoSource.EPG else LogoSource.PLAYLIST
        val urls = candidates.mapNotNull(ArtworkPolicy::url).distinct()
        if (urls.isEmpty()) diagnostics.event(origin, LogoEvent.NO_URL)
        for (url in urls) {
            val key = ArtworkPolicy.cacheKey(imageScope(scope), url, maxSide)
            val ttlMs = ArtworkPolicy.cacheTtlMs(url)
            // Live reimports change the catalog generation but not necessarily the icon.
            // Disk reuse stays source-scoped and requires the exact same normalized URL.
            val diskKey = key
            cached(key, ttlMs)?.let { diagnostics.event(origin, LogoEvent.CACHE_HIT); return it }
            if (recentMiss(key)) { diagnostics.event(origin, LogoEvent.NEGATIVE_HIT); continue }
            val stripe = (key.hashCode() and Int.MAX_VALUE) % localStripes.size
            val local = localStripes[stripe].withLock {
                cached(key, ttlMs)?.let {
                    diagnostics.event(origin, LogoEvent.CACHE_HIT)
                    return@withLock it
                }
                if (recentMiss(key)) return@withLock null
                localPermits.withPermit {
                    val saved = withContext(Dispatchers.IO) { disk?.read(diskKey, channelLogo) }
                        ?: return@withPermit null
                    val decoded = withContext(Dispatchers.IO) { decode(saved.bytes, maxSide) }
                    currentCoroutineContext().ensureActive()
                    if (decoded != null) {
                        misses.remove(key)
                        cache.put(key, Cached(decoded, nowMs(), minOf(ttlMs, saved.remainingMs)))
                        diskHits.incrementAndGet()
                        diagnostics.event(origin, LogoEvent.DISK_HIT)
                    } else withContext(Dispatchers.IO) { disk?.discard(diskKey, channelLogo) }
                    decoded
                }
            }
            if (local != null) return local
            if (cacheOnly) continue
            val bitmap = networkStripes[stripe].withLock {
                cached(key, ttlMs)?.let {
                    diagnostics.event(origin, LogoEvent.CACHE_HIT)
                    return@withLock it
                }
                if (recentMiss(key)) {
                    diagnostics.event(origin, LogoEvent.NEGATIVE_HIT)
                    return@withLock null
                }
                networkPermits.withPermit {
                    // Only an already admitted live request may finish after a row
                    // leaves composition. Queued work remains cancellable. The
                    // transport bounds the entire request to 12 seconds.
                    val fetch: suspend () -> Bitmap? = {
                    networkRequests.incrementAndGet()
                    val fetched = http.fetchResult(url, channelLogo)
                    val decoded = fetched.bytes?.let { withContext(Dispatchers.IO) { decode(it, maxSide) } }
                    currentCoroutineContext().ensureActive()
                    if (decoded != null) {
                        // Serialize publication with local reads, but never hold
                        // a local stripe across HTTP. A late disk read cannot
                        // replace a fresh network bitmap or discard its new file.
                        localStripes[stripe].withLock {
                            misses.remove(key)
                            cache.put(key, Cached(decoded, nowMs(), ttlMs))
                            if (fetched.diskTtlMs > 0) withContext(Dispatchers.IO) {
                                fetched.bytes?.let { bytes ->
                                    // Cache the actual small picon rather than a multi-
                                    // megabyte source image. Keep the smaller lossless
                                    // raster; preserve HTTP lifetime and disk quota.
                                    val saved = if (channelLogo && bytes.size > 16 * 1024) {
                                        val output = java.io.ByteArrayOutputStream()
                                        if (decoded.compress(Bitmap.CompressFormat.PNG, 100, output) &&
                                            output.size() in 1 until bytes.size) output.toByteArray() else bytes
                                    } else bytes
                                    disk?.write(diskKey, channelLogo, saved, fetched.diskTtlMs)
                                }
                            }
                        }
                        diagnostics.event(origin, LogoEvent.LOADED)
                    } else {
                        misses.put(key, nowMs())
                        diagnostics.event(origin, when (fetched.failure) {
                            ArtworkFailure.HTTP -> LogoEvent.HTTP
                            ArtworkFailure.NETWORK -> LogoEvent.NETWORK
                            ArtworkFailure.REJECTED -> LogoEvent.REJECTED
                            null -> LogoEvent.DECODE
                        })
                    }
                    decoded
                    }
                    val result = if (channelLogo) withContext(NonCancellable) { fetch() } else fetch()
                    currentCoroutineContext().ensureActive()
                    result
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
