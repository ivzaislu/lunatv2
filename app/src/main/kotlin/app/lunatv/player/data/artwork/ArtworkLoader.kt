package app.lunatv.player.data.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.lunatv.core.ArtworkPolicy
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.LogoOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.first

/** Identity of a visible channel and its current logo policy. Never contains a bitmap. */
internal data class LiveLogoRequest(val sourceId: String, val generation: String, val ordinal: Int,
    val stableId: String, val policy: ChannelLogoSource, val feeds: List<String>,
    val mapping: String?, val selection: Set<String>?, val publication: Long,
    val connectionRevision: String? = null) {
    override fun toString() = "LiveLogoRequest(redacted)"
}

/** Bounded decoded RAM cache; private compressed disk storage is for live picons only. */
internal class ArtworkLoader(private val http: ArtworkHttp = ArtworkHttp(),
                             private val disk: ArtworkDiskCache? = null,
                             ramBytes: Int = 16 * 1024 * 1024,
                             private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private data class Cached(val bitmap: Bitmap, val createdAt: Long, val ttlMs: Long)
    init { require(ramBytes >= 2) }
    private fun decodedCache(bytes: Int) = object : LruCache<String, Cached>(bytes) {
        override fun sizeOf(key: String, value: Cached) = value.bitmap.allocationByteCount
    }
    // Reserve half the existing bitmap budget for live TV; VOD cannot evict it.
    private val liveCache = decodedCache(ramBytes / 2)
    private val vodCache = decodedCache(ramBytes - ramBytes / 2)
    private fun isLive(scope: String) = scope == "epg-live" || scope.startsWith("live:")
    private fun ram(scope: String): LruCache<String, Cached> = if (isLive(scope)) liveCache else vodCache

    // A small alias to a bitmap already in the existing LRU, not another image cache.
    // The full request identity includes the published catalogue and EPG selection.
    private data class LiveRoute(val imageKey: String, val at: Long, val ttl: Long)
    private val routes = object : LruCache<LiveLogoRequest, LiveRoute>(256 * 1024) {
        override fun sizeOf(key: LiveLogoRequest, value: LiveRoute): Int = 128 + 2 * (
            key.sourceId.length + key.generation.length + key.stableId.length +
            (key.mapping?.length ?: 0) + (key.connectionRevision?.length ?: 0) + key.feeds.sumOf { it.length + 16 } +
            key.selection.orEmpty().sumOf { it.length + 16 } + value.imageKey.length)
    }
    fun cachedLive(request: LiveLogoRequest): Bitmap? {
        val route = routes.get(request) ?: return null
        if (nowMs() - route.at !in 0L until route.ttl) {
            routes.remove(request)
            return null
        }
        return cached(liveCache, route.imageKey, Long.MAX_VALUE)?.also { work.add(true, ArtworkWork.RAM_RETURN) }
    }

    /** Same path for visible rows and local lookahead. A cache-only fallback
     * is not authoritative when the preferred URL has not yet been downloaded. */
    suspend fun loadLive(request: LiveLogoRequest, cacheOnly: Boolean,
                         stillCurrent: () -> Boolean = { true },
                         validateCached: suspend () -> Boolean = { true },
                         resolve: suspend (LogoOrigin) -> String?): Bitmap? {
        if (!stillCurrent()) return null
        cachedLive(request)?.let { return if (validateCached() && stillCurrent()) it else null }
        var priorKnown = true
        var fallbackTtl = 30_000L
        for ((index, origin) in request.policy.origins.withIndex()) {
            val scope = if (origin == LogoOrigin.EPG) "epg-live" else "live:${request.sourceId}:${request.generation}"
            val url = ArtworkPolicy.url(resolve(origin))
            val bitmap = load(scope, listOf(url), 128, channelLogo = true, cacheOnly = cacheOnly)
            if (bitmap != null && url != null) {
                val key = ArtworkPolicy.cacheKey(imageScope(scope), url, 128)
                if (priorKnown && stillCurrent() && cached(liveCache, key, ArtworkPolicy.cacheTtlMs(url)) === bitmap)
                    routes.put(request, LiveRoute(key, nowMs(), if (index == 0) ArtworkPolicy.cacheTtlMs(url) else fallbackTtl))
                return bitmap
            }
            if (url != null) {
                val missedKey = ArtworkPolicy.cacheKey(imageScope(scope), url, 128)
                val age = misses.get(missedKey)?.let { nowMs() - it }
                if (age == null || age !in 0L until 30_000L) priorKnown = false
                else fallbackTtl = minOf(fallbackTtl, 30_000L - age)
            }
        }
        return null
    }
    val diagnostics = ArtworkDiagnostics()
    private val work = ArtworkWorkCounters()
    private val diskHits = java.util.concurrent.atomic.AtomicLong()
    private val networkRequests = java.util.concurrent.atomic.AtomicLong()
    fun cacheUsage(): ArtworkCacheUsage {
        val usage = disk?.usage()
        return ArtworkCacheUsage(liveCache.size() + vodCache.size(), liveCache.maxSize() + vodCache.maxSize(), usage?.bytes ?: 0L,
            usage?.maxBytes ?: 0L, diskHits.get(), networkRequests.get(), work.snapshot(true), work.snapshot(false))
    }
    fun trimMemory() { routes.evictAll(); liveCache.evictAll(); vodCache.evictAll(); misses.evictAll() }
    private val networkPermits = Semaphore(3)
    // VOD may use at most two of the three transport slots, leaving one for live TV.
    private val vodNetworkPermits = Semaphore(2)
    // At most one background request can enter either shared VOD slot.
    private val vodBackgroundPermits = Semaphore(1)
    private val mutableVodRevision = MutableStateFlow(0L)
    val vodRevision = mutableVodRevision.asStateFlow()
    // Slow network misses must not occupy the slots needed for cached images.
    private val localPermits = Semaphore(2)
    // Independent stripes: even a hash collision with a slow HTTP request
    // must not delay a cached image. Same-key work is still coalesced per phase.
    private val localStripes = Array(128) { Mutex() }
    private val networkStripes = Array(128) { Mutex() }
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

    private fun cached(cache: LruCache<String, Cached>, key: String, ttlMs: Long): Bitmap? {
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
        return cached(ram(scope), key, ArtworkPolicy.cacheTtlMs(url)) == null && recentMiss(key)
    }

    /** A saved favorite may reference the existing VOD bitmap by its safe
     * digest only. No disk VOD cache, URL lookup, extra bitmap or new budget. */
    fun cachedVodKey(key: String?): Bitmap? {
        if (key == null || key.length != 64 || key.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return cached(vodCache, key, Long.MAX_VALUE)?.also { work.add(false, ArtworkWork.RAM_RETURN) }
    }

    /** Synchronous RAM hit: re-entering an already decoded card needs no blank frame. */
    fun cachedCandidate(scope: String, candidates: List<String?>, maxSide: Int): Bitmap? {
        // A cached lower-priority image is not the final choice while the preferred
        // URL is still unknown. Otherwise it flashes before a successful upgrade.
        for (url in candidates.mapNotNull(ArtworkPolicy::url).distinct()) {
            val key = ArtworkPolicy.cacheKey(imageScope(scope), url, maxSide)
            cached(ram(scope), key, ArtworkPolicy.cacheTtlMs(url))?.let {
                work.add(isLive(scope), ArtworkWork.RAM_RETURN)
                return it
            }
            if (!recentMiss(key)) return null
        }
        return null
    }

    /** A visible preview may have missed before another request published its
     * bitmap. Observe existing cache publications only; never retry HTTP here.
     * StateFlow's initial emission also closes the load/subscribe race. */
    suspend fun awaitVodCandidate(scope: String, candidates: List<String?>, maxSide: Int): Bitmap? {
        require(!isLive(scope))
        if (candidates.none { ArtworkPolicy.url(it) != null }) return null
        return vodRevision.mapNotNull { cachedCandidate(scope, candidates, maxSide) }.first()
    }

    suspend fun load(scope: String, candidates: List<String?>, maxSide: Int,
                     channelLogo: Boolean = false, cacheOnly: Boolean = false,
                     backgroundVod: Boolean = false, prefetch: Boolean = false): Bitmap? {
        require(maxSide in 32..1024)
        require(!prefetch || (backgroundVod && !channelLogo && !isLive(scope)))
        val cache = ram(scope)
        val live = isLive(scope)
        val origin = if (!channelLogo) null else if (scope == "epg-live") LogoSource.EPG else LogoSource.PLAYLIST
        val urls = candidates.mapNotNull(ArtworkPolicy::url).distinct()
        if (urls.isEmpty()) diagnostics.event(origin, LogoEvent.NO_URL)
        for (url in urls) {
            val key = ArtworkPolicy.cacheKey(imageScope(scope), url, maxSide)
            val ttlMs = ArtworkPolicy.cacheTtlMs(url)
            // Live reimports change the catalog generation but not necessarily the icon.
            // Disk reuse stays source-scoped and requires the exact same normalized URL.
            val diskKey = key
            cached(cache, key, ttlMs)?.let {
                work.add(live, ArtworkWork.RAM_RETURN)
                diagnostics.event(origin, LogoEvent.CACHE_HIT)
                return it
            }
            if (recentMiss(key)) { diagnostics.event(origin, LogoEvent.NEGATIVE_HIT); continue }
            val stripe = (key.hashCode() and Int.MAX_VALUE) % 64 + if (isLive(scope)) 0 else 64
            val local = if (channelLogo) localStripes[stripe].withLock {
                cached(cache, key, ttlMs)?.let {
                    work.add(live, ArtworkWork.RAM_RETURN)
                    diagnostics.event(origin, LogoEvent.CACHE_HIT)
                    return@withLock it
                }
                if (recentMiss(key)) return@withLock null
                localPermits.withPermit {
                    val saved = withContext(Dispatchers.IO) { disk?.read(diskKey, channelLogo) }
                        ?: return@withPermit null
                    val decoded = withContext(Dispatchers.IO) { measuredDecode(saved.bytes, maxSide, live) }
                    currentCoroutineContext().ensureActive()
                    if (decoded != null) {
                        misses.remove(key)
                        cache.put(key, Cached(decoded, nowMs(), minOf(ttlMs, saved.remainingMs)))
                        diskHits.incrementAndGet()
                        diagnostics.event(origin, LogoEvent.DISK_HIT)
                    } else withContext(Dispatchers.IO) { disk?.discard(diskKey, channelLogo) }
                    decoded
                }
            } else null
            if (local != null) return local
            if (cacheOnly) continue
            // Speculation may use spare RAM only; never evict a visible bitmap.
            fun roomFor(bytes: Int) = cache.maxSize() - cache.size() >= bytes
            var capacityRefused = false
            suspend fun networkImage(): Bitmap? = networkStripes[stripe].withLock {
                cached(cache, key, ttlMs)?.let {
                    work.add(live, ArtworkWork.RAM_RETURN)
                    diagnostics.event(origin, LogoEvent.CACHE_HIT)
                    return@withLock it
                }
                if (recentMiss(key)) {
                    diagnostics.event(origin, LogoEvent.NEGATIVE_HIT)
                    return@withLock null
                }
                if (prefetch && !roomFor(maxSide * maxSide * 4)) {
                    capacityRefused = true
                    return@withLock null
                }
                val network: suspend () -> Bitmap? = {
                    networkPermits.withPermit {
                    // Only an already admitted live request may finish after a row
                    // leaves composition. Queued work remains cancellable. The
                    // transport bounds the entire request to 12 seconds.
                    val fetch: suspend () -> Bitmap? = fetch@{
                    networkRequests.incrementAndGet()
                    work.add(live, ArtworkWork.HTTP_START)
                    val fetched = http.fetchResult(url, channelLogo)
                    val decoded = fetched.bytes?.let { withContext(Dispatchers.IO) { measuredDecode(it, maxSide, live) } }
                    currentCoroutineContext().ensureActive()
                    if (decoded != null) {
                        // Serialize publication with local reads, but never hold
                        // a local stripe across HTTP. A late disk read cannot
                        // replace a fresh network bitmap or discard its new file.
                        localStripes[stripe].withLock {
                            misses.remove(key)
                            val admitted = synchronized(cache) {
                                if (prefetch && !roomFor(decoded.allocationByteCount)) false
                                else {
                                    cache.put(key, Cached(decoded, nowMs(), ttlMs))
                                    true
                                }
                            }
                            if (!admitted) {
                                capacityRefused = true
                                return@fetch null
                            }
                            if (channelLogo && fetched.diskTtlMs > 0) withContext(Dispatchers.IO) {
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
                    if (!isLive(scope)) mutableVodRevision.update { it + 1 }
                    decoded
                    }
                    val result = if (channelLogo) withContext(NonCancellable) { fetch() } else fetch()
                    currentCoroutineContext().ensureActive()
                    result
                    }
                }
                if (channelLogo) network() else vodNetworkPermits.withPermit { network() }
            }
            // Acquire the background gate before any stripe or transport slot.
            val bitmap = if (backgroundVod && !channelLogo) vodBackgroundPermits.withPermit { networkImage() }
                else networkImage()
            if (bitmap != null) return bitmap
            // A skipped preferred URL is not a failed image: don't select a
            // lower-priority provider fallback just because speculative RAM is full.
            if (capacityRefused) return null
        }
        return null
    }

    private fun measuredDecode(bytes: ByteArray, maxSide: Int, live: Boolean): Bitmap? {
        val started = SystemClock.elapsedRealtime()
        val decoded = decode(bytes, maxSide)
        work.add(live, ArtworkWork.DECODE_ATTEMPT)
        if (decoded != null) work.add(live, ArtworkWork.DECODE_SUCCESS)
        work.add(live, ArtworkWork.DECODE_MS, (SystemClock.elapsedRealtime() - started).coerceAtLeast(0))
        return decoded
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
