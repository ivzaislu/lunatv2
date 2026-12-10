package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val GLOBAL_EPG_SCOPE = "global-xmltv"
internal const val EPG_FEED_SCOPE_PREFIX = "global-feed:"
internal fun epgFeedScope(url: String) = EPG_FEED_SCOPE_PREFIX + PlaylistIdentity.digest("epg.feed.v1", url)

internal class GuideInput(val urls: List<String>, val shiftMinutes: Int, val ids: Map<GuideChannelKey, String>,
                          val shared: Boolean = false, val names: Map<GuideChannelKey, List<String>> = emptyMap(),
                          val authenticatedXmltv: Boolean = false,
                          val selectedScopes: Set<String>? = null,
                          val automaticRevision: String? = null) {
    val offsetMs get() = if (shared) shiftMinutes * 60_000L else 0L
    val feedCount get() = if (automaticRevision != null) 1 else urls.size
    private val sharedFingerprint by lazy { PlaylistIdentity.digest("epg.global.v1", *urls.toTypedArray()) }
    fun scope(ref: PlaylistRef?): String = if (shared) GLOBAL_EPG_SCOPE else requireNotNull(ref).sourceId
    fun fingerprint(ref: PlaylistRef?): String =
        if (shared) sharedFingerprint
        else requireNotNull(ref).let {
            if (automaticRevision != null) "auto:v1:" + PlaylistIdentity.digest("epg.xtream.revision.v1",
                it.sourceId, it.generation, automaticRevision, shiftMinutes.toString())
            else PlaylistIdentity.digest("epg.cache.v2", it.sourceId, it.generation, shiftMinutes.toString(),
                *(if (authenticatedXmltv) (listOf("xtream.auto") + urls).toTypedArray() else urls.toTypedArray()))
        }
    fun withChannels(ids: Map<GuideChannelKey, String>, names: Map<GuideChannelKey, List<String>>) =
        GuideInput(urls, shiftMinutes, ids, shared, names, authenticatedXmltv, selectedScopes, automaticRevision)
    fun rawWindow(window: GuideWindow) = GuideWindow(
        (window.startMs - offsetMs).coerceAtLeast(0),
        (window.endMs - offsetMs).coerceAtLeast(1))
    override fun toString() = "GuideInput(redacted)"
}

internal class EmptyEpgImport : IllegalStateException("No programmes in EPG window")

internal enum class GuideCacheStatus { READY, UPDATING, STALE, NO_SOURCE }
internal data class EpgImportOutcome(val snapshot: EpgSnapshot, val status: GuideCacheStatus)

/** One source-wide XMLTV snapshot, shared across groups and screen reopenings.
 * Only the requested window and up to 50 channel schedules are read into memory.
 */
internal class XmltvGuideRepository(
    private val reader: CatalogReader,
    private val channels: List<PlaylistListing>,
    private val cache: EpgCacheStore,
    private val preferences: suspend () -> GuidePreferences = { GuidePreferences() },
    private val mappings: suspend () -> Map<String, String> = { emptyMap() },
    private val clock: () -> Long = System::currentTimeMillis
) : GuideRepository {
    companion object {
        private val operations = java.util.concurrent.atomic.AtomicLong()
    }
    private val refs by lazy { channels.associate { GuideChannelKey.live(it) to it.ref } }
    private val refresh = AtomicBoolean()
    private val mutableStatus = MutableStateFlow(GuideCacheStatus.READY)
    val status = mutableStatus.asStateFlow()
    fun requestRefresh() { refresh.set(true); EpgDiagnostics.event(DiagnosticEvent.EPG_MANUAL_REQUEST) }
    val cacheRevision = cache.revision

    /** Null means no compatible published window. Empty schedules are a valid cached result. */
    suspend fun cachedSchedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule>? =
        withContext(Dispatchers.IO) {
            require(channels.size <= 50 && channels.distinct().size == channels.size)
            cachedSchedulesForRefs(channels.map { refs[it] ?: throw CatalogChanged() }, window)
        }

    /** The guide screen already owns the published refs for its visible rows.
     * Avoid building a catalogue-wide lookup solely to turn those rows back into refs. */
    suspend fun cachedSchedulesForRefs(requested: List<PlaylistRef>, window: GuideWindow): List<GuideSchedule>? =
        withContext(Dispatchers.IO) {
            require(requested.size <= 50)
            val channels = requested.map { GuideChannelKey(it.sourceId, it.stableId) }
            require(channels.distinct().size == channels.size)
            if (requested.isEmpty()) return@withContext emptyList()
            val partitions = requested.groupBy { it.sourceId to it.generation }
            if (partitions.size > 1) {
                val result = ArrayList<GuideSchedule>()
                var available = false
                for (part in partitions.values) {
                    val cached = cachedSchedulesForRefs(part, window) ?: continue
                    available = true
                    result.addAll(cached)
                }
                if (!available) return@withContext null
                val byKey = result.associateBy { it.channel }
                return@withContext GuidePolicy.validate(channels, channels.mapNotNull { byKey[it] })
            }
            val first = requested.first()
            val input = reader.guideInput(requested)
            if (input == null) {
                if (reader.allowsNativeGuideFallback(first) && reader.mayHaveNativeGuide(first)) {
                    // A missing native row must not hide cached rows in this
                    // source, or any XMLTV rows in a combined catalogue.
                    val native = requested.mapNotNull { reader.nativeCached(it, window) }
                    if (native.isEmpty()) return@withContext null
                    mutableStatus.value = GuideCacheStatus.READY
                    return@withContext GuidePolicy.validate(channels, native)
                }
                mutableStatus.value = GuideCacheStatus.NO_SOURCE
                return@withContext channels.map { GuideSchedule(it, emptyList()) }
            }
            reader.prepareGuideSnapshot(cache, first, input)
            val raw = input.rawWindow(window)
            val result = cache.readSchedules(input.scope(first), input.fingerprint(first), raw.startMs, raw.endMs,
                channels, input, mappings()) ?: return@withContext null
            currentCoroutineContext().ensureActive()
            if (!reader.guideStillCurrent(first, input)) throw CatalogChanged()
            GuidePolicy.validate(channels, result.second)
        }

    /** Both the grid and the player list consume this local-only page reader.
     * Publish the visible part first, then the rest; missing rows never block
     * unrelated cached channels. Keep a single publication version throughout. */
    suspend fun cachedVisibleSchedules(requested: List<PlaylistRef>, firstVisibleOffset: Int,
                                       window: GuideWindow,
                                       onVisible: (List<GuideSchedule>) -> Unit): List<GuideSchedule>? {
        require(requested.size <= 50)
        if (requested.size <= 12) return cachedSchedulesForRefs(requested, window)
        val version = cacheRevision.value
        val first = firstVisibleOffset.coerceIn(0, requested.lastIndex)
        val visible = requested.subList(first, minOf(requested.size, first + 12))
        val firstRows = cachedSchedulesForRefs(visible, window)
        if (cacheRevision.value != version) return null
        if (firstRows != null) onVisible(firstRows)
        val remaining = requested.filterNot { it in visible }
        val rest = cachedSchedulesForRefs(remaining, window)
        if (cacheRevision.value != version) return null
        if (firstRows == null && rest == null) return null
        val byKey = (firstRows.orEmpty() + rest.orEmpty()).associateBy { it.channel }
        return requested.mapNotNull { byKey[GuideChannelKey(it.sourceId, it.stableId)] }
    }

    override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule> =
        withContext(Dispatchers.IO) {
            require(channels.size <= 50 && channels.distinct().size == channels.size)
            if (channels.isEmpty()) return@withContext emptyList()
            val requested = channels.map { refs[it] ?: throw CatalogChanged() }
            val partitions = requested.groupBy { it.sourceId to it.generation }
            if (partitions.size > 1) {
                val force = refresh.getAndSet(false)
                val result = ArrayList<GuideSchedule>()
                for (part in partitions.values) {
                    if (force) refresh.set(true)
                    val keys = part.map { GuideChannelKey(it.sourceId, it.stableId) }
                    result.addAll(schedules(keys, window))
                }
                val byKey = result.associateBy { it.channel }
                return@withContext GuidePolicy.validate(channels, channels.map { byKey.getValue(it) })
            }
            val first = requested.first()
            val input = reader.guideInput(requested)
            if (input == null) {
                if (reader.allowsNativeGuideFallback(first) && reader.hasNativeGuide(first)) {
                    val force = refresh.getAndSet(false)
                    mutableStatus.value = GuideCacheStatus.UPDATING
                    try {
                        val native = requested.map { ref -> reader.nativeSchedule(ref, window, force)
                            ?: GuideSchedule(GuideChannelKey(ref.sourceId, ref.stableId), emptyList()) }
                        mutableStatus.value = GuideCacheStatus.READY
                        return@withContext GuidePolicy.validate(channels, native)
                    } catch (e: CancellationException) { throw e }
                      catch (e: Exception) { mutableStatus.value = GuideCacheStatus.STALE; throw e }
                }
                mutableStatus.value = GuideCacheStatus.NO_SOURCE
                return@withContext channels.map { GuideSchedule(it, emptyList()) }
            }
            val raw = input.rawWindow(window)
            // An old merged snapshot cannot distinguish feed owners; convert
            // it to the existing per-feed manifest before reading a selection.
            val convert = input.selectedScopes != null &&
                cache.snapshot(GLOBAL_EPG_SCOPE)?.let { !cache.isManifest(it) } == true
            obtainSnapshot(first, requested, input, raw, refresh.getAndSet(false) || convert)
            if (!reader.guideStillCurrent(first, input)) throw CatalogChanged()
            val rows = cache.readSchedules(input.scope(first), input.fingerprint(first), raw.startMs, raw.endMs,
                channels, input, mappings()) ?: throw CatalogChanged()
            GuidePolicy.validate(channels, rows.second)
        }

    /** Native rows are fetched only when visible; XMLTV refresh stays
     * source-wide and independent of the visible row/window. */
    suspend fun refreshXmltv(channels: List<GuideChannelKey>, window: GuideWindow) = withContext(Dispatchers.IO) {
        require(channels.size <= 50 && channels.distinct().size == channels.size)
        refreshXmltvForRefs(channels.map { refs[it] ?: throw CatalogChanged() }, window)
    }

    suspend fun refreshXmltvForRefs(requested: List<PlaylistRef>, window: GuideWindow): Unit = withContext(Dispatchers.IO) {
        require(requested.size <= 50)
        // UI callers must explicitly request a refresh. Automatic checks belong
        // to EpgService, never to a visible guide window.
        if (!refresh.getAndSet(false)) return@withContext
        var hasXmltv = false
        val refreshed = HashSet<String>()
        for (part in requested.groupBy { it.sourceId to it.generation }.values) {
            val input = reader.guideInput(part) ?: continue
            hasXmltv = true
            val first = part.first()
            val raw = input.rawWindow(window)
            val fingerprint = input.fingerprint(first)
            if (refreshed.add(fingerprint + ":" + raw.startMs + ":" + raw.endMs))
                obtainSnapshot(first, part, input, raw, true)
        }
        if (!hasXmltv) mutableStatus.value = if (requested.any { reader.hasNativeGuide(it) }) GuideCacheStatus.READY
            else GuideCacheStatus.NO_SOURCE
    }

    suspend fun nativeCached(channel: GuideChannelKey, window: GuideWindow): GuideSchedule? =
        withContext(Dispatchers.IO) { nativeCached(refs[channel] ?: throw CatalogChanged(), window) }

    suspend fun nativeCached(ref: PlaylistRef, window: GuideWindow): GuideSchedule? {
        if (!reader.mayHaveNativeGuide(ref) || !reader.allowsNativeGuideFallback(ref) ||
            reader.guideConfiguration(ref) != null) return null
        return reader.nativeCached(ref, window)
    }

    /** Null denotes a row governed by XMLTV or a source with no native guide. */
    suspend fun nativeOnDemand(channel: GuideChannelKey, window: GuideWindow,
                               force: Boolean = false): GuideSchedule? =
        withContext(Dispatchers.IO) { nativeOnDemand(refs[channel] ?: throw CatalogChanged(), window, force) }

    suspend fun nativeOnDemand(ref: PlaylistRef, window: GuideWindow,
                               force: Boolean = false): GuideSchedule? {
        if (!reader.mayHaveNativeGuide(ref) || !reader.allowsNativeGuideFallback(ref) ||
            reader.guideConfiguration(ref) != null) return null
        return reader.nativeSchedule(ref, window, force)
    }

    /** Source-wide refresh without constructing a catalog index or reading UI schedules. */
    suspend fun refreshSource(source: CatalogSource, force: Boolean = false): GuideCacheStatus = withContext(Dispatchers.IO) {
        // Only used to resolve source configuration against the published generation.
        val ref = PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe")
        val requested = listOf(ref)
        val now = clock()
        val window = GuideWindow(now, now + 2 * 3600000L)
        val input = reader.guideInput(requested) ?: run {
            EpgDiagnostics.event(DiagnosticEvent.EPG_NO_SOURCE, DiagnosticField.GLOBAL to 0L)
            return@withContext GuideCacheStatus.NO_SOURCE
        }
        obtainSnapshot(ref, requested, input, input.rawWindow(window), force)
        mutableStatus.value
    }

    /** Download the global guide even when no playlist has been added. */
    suspend fun refreshGlobal(force: Boolean = false, onlyUrl: String? = null): GuideCacheStatus = withContext(Dispatchers.IO) {
        val input = reader.globalGuideInput() ?: run {
            EpgDiagnostics.event(DiagnosticEvent.EPG_NO_SOURCE, DiagnosticField.GLOBAL to 1L)
            return@withContext GuideCacheStatus.NO_SOURCE
        }
        val now = clock()
        require(onlyUrl == null || onlyUrl in input.urls)
        obtainSnapshot(null, emptyList(), input, GuideWindow(now, now + 7200000L), force, onlyUrl)
        mutableStatus.value
    }

    /** Global import identity is independent of playlist refs and screen navigation.
     * Shared work runs in the app scope; callers only await it.
     * Retry once for a different date window if the joined import did not cover it.
     */
    private suspend fun obtainSnapshot(
        ref: PlaylistRef?, requested: List<PlaylistRef>, input: GuideInput,
        window: GuideWindow, force: Boolean, onlyUrl: String? = null
    ): EpgSnapshot {
        val importRef = if (input.shared) null else ref
        val importRefs = if (input.shared) emptyList() else requested
        val config = if (input.shared) GuideInput(input.urls, 0, emptyMap(), shared = true) else input
        val fingerprint = config.fingerprint(importRef)
        repeat(2) { attempt ->
            val result = cache.sharedImport(fingerprint) {
                cache.mutex.withLock {
                    val fresh = currentInput(importRef, importRefs) ?: throw CatalogChanged()
                    if (fresh.fingerprint(importRef) != fingerprint ||
                        fresh.shiftMinutes != config.shiftMinutes || fresh.ids != config.ids) throw CatalogChanged()
                    if (importRef != null) reader.prepareGuideSnapshot(cache, importRef, config)
                    val snapshot = if (config.shared) ensureGlobal(config, window, force && attempt == 0, onlyUrl)
                        else ensureSnapshot(importRef, importRefs, config, window, force && attempt == 0)
                    EpgImportOutcome(snapshot, mutableStatus.value)
                }
            }
            mutableStatus.value = result.status
            if (result.snapshot.covers(fingerprint, window.startMs, window.endMs)) return result.snapshot
        }
        throw IllegalStateException("EPG snapshot does not cover requested window")
    }

    private suspend fun currentInput(ref: PlaylistRef?, requested: List<PlaylistRef>): GuideInput? =
        if (ref == null) reader.globalGuideInput() else reader.guideInput(requested)

    /** Per-URL snapshots are independent of playlist and of ordering. Only the small
     * manifest changes on reorder. Preserve a legacy merged cache during the first
     * conversion until every feed has a usable replacement. */
    private suspend fun ensureGlobal(input: GuideInput, window: GuideWindow, force: Boolean,
                                     onlyUrl: String?): EpgSnapshot {
        val fingerprint = input.fingerprint(null)
        val prefs = preferences().normalized()
        val old = cache.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.covers(fingerprint, window.startMs, window.endMs) }
        val legacy = old != null && !cache.isManifest(old)
        if (legacy && !force && onlyUrl == null && old!!.fresh(clock(), prefs.refreshMs)) {
            mutableStatus.value = GuideCacheStatus.READY
            return requireNotNull(old)
        }
        fun ready() = input.urls.mapIndexedNotNull { index, url ->
            val scope = epgFeedScope(url)
            cache.snapshot(scope)?.takeIf { it.covers(scope, window.startMs, window.endMs) }?.let { index to it }
        }
        val initial = ready()
        if (!force && onlyUrl == null && !legacy && old != null && initial.size == input.urls.size &&
            initial.all { it.second.fresh(clock(), prefs.refreshMs) && !cache.backoff(it.second.sourceId, it.second.fingerprint) }) {
            // Recover from a process death between feed and manifest publication, or a reorder.
            val context = currentCoroutineContext()
            context.ensureActive()
            if (reader.globalGuideInput()?.fingerprint(null) != fingerprint) throw CatalogChanged()
            val result = cache.publishManifest(fingerprint, initial) { context.ensureActive() }
            mutableStatus.value = GuideCacheStatus.READY
            cache.pruneFeeds(reader.globalFeedConfiguration().saved.map(::epgFeedScope).toSet())
            return result
        }
        val operation = operations.incrementAndGet()
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000L
        mutableStatus.value = GuideCacheStatus.UPDATING
        cache.report(EpgImportProgress(operation, EpgImportStage.CONNECTING, feeds = input.urls.size))
        EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_START, DiagnosticField.OPERATION to operation,
            DiagnosticField.GLOBAL to 1L, DiagnosticField.FEEDS to input.urls.size.toLong(),
            DiagnosticField.FORCE to if (force) 1L else 0L, DiagnosticField.HAS_CACHE to if (old != null) 1L else 0L)
        var failures = 0
        var lastFailure: Exception? = null
        val context = currentCoroutineContext()
        suspend fun publishAvailable(): EpgSnapshot? {
            context.ensureActive()
            if (reader.globalGuideInput()?.fingerprint(null) != fingerprint) throw CatalogChanged()
            val members = ready()
            if (members.isEmpty() || legacy && members.size < input.urls.size) return old
            val before = cache.snapshot(GLOBAL_EPG_SCOPE)?.generation
            val start = System.nanoTime()
            val result = cache.publishManifest(fingerprint, members) { context.ensureActive() }
            if (before != result.generation) EpgDiagnostics.event(DiagnosticEvent.EPG_MANIFEST_PUBLISH,
                DiagnosticField.OPERATION to operation, DiagnosticField.READY_FEEDS to members.size.toLong(),
                DiagnosticField.FEEDS to input.urls.size.toLong(),
                DiagnosticField.PUBLISH_MS to ((System.nanoTime() - start) / 1_000_000L))
            return result
        }
        try {
            // Reuse already downloaded members even if the configured list was reordered.
            var result = publishAvailable()
            for ((index, url) in input.urls.withIndex()) {
                context.ensureActive()
                if (reader.globalGuideInput()?.fingerprint(null) != fingerprint) throw CatalogChanged()
                val scope = epgFeedScope(url)
                val previous = cache.snapshot(scope)?.takeIf { it.covers(scope, window.startMs, window.endMs) }
                if (onlyUrl != null && onlyUrl != url) continue
                val forced = force && (onlyUrl == null || onlyUrl == url)
                if (!forced && cache.backoff(scope, scope)) { failures++; continue }
                if (!forced && previous?.fresh(clock(), prefs.refreshMs) == true) {
                    EpgDiagnostics.event(DiagnosticEvent.EPG_FEED_CACHE_HIT, DiagnosticField.OPERATION to operation,
                        DiagnosticField.FEED to (index + 1L))
                    continue
                }
                try {
                    val used = reader.globalFeedConfiguration().saved.asSequence().filter { it != url }
                        .map(::epgFeedScope).mapNotNull(cache::snapshot)
                        .sumOf { it.storedEntries ?: cache.storedStats(it.sourceId, it.generation).entries }
                    val budget = (2_000_000L - used).coerceIn(0L, 2_000_000L).toInt()
                    if (budget == 0) throw IllegalStateException("EPG aggregate limit")
                    import(operation, null, emptyList(), input, fingerprint, window, previous, index, budget)
                    cache.succeeded(scope)
                } catch (e: CancellationException) { throw e }
                catch (e: CatalogChanged) { throw e }
                catch (e: Exception) {
                    cache.failed(scope, scope)
                    failures++
                    lastFailure = e
                }
                result = publishAvailable()
            }
            result = publishAvailable() ?: result
            if (result == null) throw lastFailure ?: IllegalStateException("No usable EPG feed")
            if (!cache.isManifest(result)) {
                // Keep the compatible legacy snapshot until conversion is complete.
                mutableStatus.value = GuideCacheStatus.STALE
            } else {
                cache.pruneFeeds(reader.globalFeedConfiguration().saved.map(::epgFeedScope).toSet())
                mutableStatus.value = if (failures > 0 || ready().size != input.urls.size ||
                    ready().any { cache.backoff(it.second.sourceId, it.second.fingerprint) })
                    GuideCacheStatus.STALE else GuideCacheStatus.READY
            }
            val counts = cache.counts(GLOBAL_EPG_SCOPE, fingerprint)
            EpgDiagnostics.event(DiagnosticEvent.EPG_PUBLISH, DiagnosticField.OPERATION to operation,
                DiagnosticField.ENTRIES to (counts?.first ?: 0L), DiagnosticField.CHANNELS to (counts?.second?.toLong() ?: 0L),
                DiagnosticField.READY_FEEDS to ready().size.toLong(), DiagnosticField.FEEDS to input.urls.size.toLong())
            if (mutableStatus.value == GuideCacheStatus.STALE) {
                cache.finish(operation, EpgImportStage.FAILED,
                    (lastFailure as? XmltvLoadException)?.reason?.code ?: if (lastFailure is EmptyEpgImport) 10 else 0,
                    (lastFailure as? XmltvLoadException)?.httpCode ?: 0)
                EpgDiagnostics.event(DiagnosticEvent.EPG_PARTIAL_REFRESH, DiagnosticField.OPERATION to operation,
                    DiagnosticField.READY_FEEDS to ready().size.toLong(),
                    DiagnosticField.FAILED_FEEDS to failures.toLong(), DiagnosticField.ELAPSED_MS to elapsed())
            } else {
                cache.finish(operation, EpgImportStage.DONE)
                EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_DONE, DiagnosticField.OPERATION to operation,
                    DiagnosticField.ELAPSED_MS to elapsed())
            }
            return result
        } catch (e: CancellationException) {
            cache.finish(operation, EpgImportStage.CANCELED)
            EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_CANCELED, DiagnosticField.OPERATION to operation,
                DiagnosticField.ELAPSED_MS to elapsed())
            throw e
        } catch (e: Exception) {
            cache.finish(operation, EpgImportStage.FAILED,
                (e as? XmltvLoadException)?.reason?.code ?: if (e is EmptyEpgImport) 10 else 0,
                (e as? XmltvLoadException)?.httpCode ?: 0)
            mutableStatus.value = GuideCacheStatus.STALE
            EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_FAILED, DiagnosticField.OPERATION to operation,
                DiagnosticField.ELAPSED_MS to elapsed(), DiagnosticField.HAS_CACHE to if (old != null) 1L else 0L,
                DiagnosticField.ERROR_CODE to ((e as? XmltvLoadException)?.reason?.code?.toLong() ?: if (e is EmptyEpgImport) 10L else 0L))
            throw e
        }
    }

    private suspend fun ensureSnapshot(
        first: PlaylistRef?, requested: List<PlaylistRef>, input: GuideInput,
        window: GuideWindow, force: Boolean
    ): EpgSnapshot {
        val prefs = preferences().normalized()
        val fingerprint = input.fingerprint(first)
        val scope = input.scope(first)
        val old = cache.snapshot(scope)?.takeIf {
            it.covers(fingerprint, window.startMs, window.endMs)
        }
        val global = if (input.shared) 1L else 0L
        return if (!force && cache.backoff(scope, fingerprint)) {
            EpgDiagnostics.event(DiagnosticEvent.EPG_RETRY_DEFERRED, DiagnosticField.GLOBAL to global,
                DiagnosticField.HAS_CACHE to if (old != null) 1L else 0L)
            mutableStatus.value = GuideCacheStatus.STALE
            old ?: throw IllegalStateException("EPG retry deferred")
        } else if (!force && old?.fresh(clock(), prefs.refreshMs) == true) {
            mutableStatus.value = GuideCacheStatus.READY
            if (Diagnostics.enabled) EpgDiagnostics.event(DiagnosticEvent.EPG_CACHE_HIT,
                DiagnosticField.GLOBAL to global, DiagnosticField.AGE_MS to (clock() - old.loadedMs))
            old
        } else {
            mutableStatus.value = GuideCacheStatus.UPDATING
            val operation = operations.incrementAndGet()
            val started = System.nanoTime()
            fun elapsed() = (System.nanoTime() - started) / 1_000_000L
            EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_START, DiagnosticField.OPERATION to operation,
                DiagnosticField.GLOBAL to global, DiagnosticField.FEEDS to input.feedCount.toLong(),
                DiagnosticField.FORCE to if (force) 1L else 0L, DiagnosticField.HAS_CACHE to if (old != null) 1L else 0L)
            cache.report(EpgImportProgress(operation, EpgImportStage.CONNECTING, feeds = input.feedCount))
            try {
                val updated = import(operation, first, requested, input, fingerprint, window,
                    cache.snapshot(scope)?.takeIf { it.fingerprint == fingerprint })
                cache.succeeded(scope)
                cache.finish(operation, EpgImportStage.DONE)
                mutableStatus.value = GuideCacheStatus.READY
                EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_DONE, DiagnosticField.OPERATION to operation,
                    DiagnosticField.ELAPSED_MS to elapsed())
                updated
            } catch (e: CancellationException) {
                cache.finish(operation, EpgImportStage.CANCELED)
                EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_CANCELED, DiagnosticField.OPERATION to operation,
                    DiagnosticField.ELAPSED_MS to elapsed())
                throw e
            } catch (e: Exception) {
                cache.finish(operation, EpgImportStage.FAILED, (e as? XmltvLoadException)?.reason?.code ?: if (e is EmptyEpgImport) 10 else 0,
                    (e as? XmltvLoadException)?.httpCode ?: 0)
                EpgDiagnostics.event(DiagnosticEvent.EPG_REFRESH_FAILED, DiagnosticField.OPERATION to operation,
                    DiagnosticField.ELAPSED_MS to elapsed(), DiagnosticField.HAS_CACHE to if (old != null) 1L else 0L,
                    DiagnosticField.ERROR_CODE to ((e as? XmltvLoadException)?.reason?.code?.toLong() ?: if (e is EmptyEpgImport) 10L else 0L))
                currentCoroutineContext().ensureActive()
                val fresh = currentInput(first, requested) ?: throw CatalogChanged()
                if (fresh.fingerprint(first) != fingerprint || fresh.ids != input.ids || fresh.shiftMinutes != input.shiftMinutes) throw CatalogChanged()
                cache.failed(scope, fingerprint)
                if (old == null) throw e
                mutableStatus.value = GuideCacheStatus.STALE
                old
            }
        }
    }

    private suspend fun import(
        operation: Long, ref: PlaylistRef?, requested: List<PlaylistRef>, input: GuideInput,
        fingerprint: String, window: GuideWindow, old: EpgSnapshot?, singleFeed: Int? = null, globalBudget: Int = 2_000_000
    ): EpgSnapshot {
        val day = 86_400_000L
        val now = clock()
        val anchor = if (window.startMs >= now - 8 * day && window.endMs <= now + 8 * day) now else window.startMs
        val start = (anchor - 8 * day).coerceAtLeast(0)
        val end = anchor + 8 * day
        val urls = reader.guideDownloadUrls(ref, input)
        val scope = singleFeed?.let { epgFeedScope(urls[it]) } ?: input.scope(ref)
        val snapshotFingerprint = if (singleFeed != null) scope else fingerprint
        val ids = if (input.shared) null else reader.guideIds(requireNotNull(ref))
        val spool = cache.prepareSpool()
        val generation = cache.begin(scope)
        try {
            val emitted = if (ids?.isEmpty() == true) 0 else suspendCancellableCoroutine<Int> { continuation ->
                val active = java.util.concurrent.atomic.AtomicReference<XmltvHttpLoad?>()
                continuation.invokeOnCancellation { active.get()?.cancel() }
                val result = runCatching {
                    val maxEntries = if (input.shared) globalBudget else 500_000
                    val remainingIds = ids?.toMutableSet()
                    val covered = hashSetOf<String>()
                    var total = 0
                    // Earlier feeds own a channel if they provide at least one programme in the
                    // import window. Later feeds fill only missing channels, never interleave schedules.
                    // Legacy playlist imports remain atomic. Global imports call this for one feed.
                    for ((index, url) in urls.withIndex()) {
                        if (singleFeed != null && singleFeed != index) continue
                        if (remainingIds?.isEmpty() == true) break
                        if (!continuation.isActive) throw CancellationException("EPG canceled")
                        if (total >= maxEntries)
                            throw IllegalStateException("EPG aggregate limit")
                        val load = XmltvHttpLoader(XmltvHttpLimits(totalTimeoutMs = 900_000L,
                            maxRedirects = if (input.authenticatedXmltv) 0 else 5,
                            parseTimeoutMs = 180_000L,
                            xml = XmltvLimits(maxBytes = if (input.shared) 768L * 1024 * 1024 else 128L * 1024 * 1024,
                                maxMatched = maxEntries - total, maxTextChars = 2048))).newLoad(url)
                        active.set(load)
                        if (!continuation.isActive) load.cancel()
                        val feed = index.toLong() + 1
                        val feedStart = System.nanoTime()
                        fun feedElapsed() = (System.nanoTime() - feedStart) / 1_000_000L
                        EpgDiagnostics.event(DiagnosticEvent.EPG_FEED_START, DiagnosticField.OPERATION to operation,
                            DiagnosticField.FEED to feed, DiagnosticField.FEEDS to urls.size.toLong())
                        var written = 0L
                        var downloadMs = 0L
                        var lastParseLog = feedStart
                        var receivedBytes = 0L
                        var contentBytes = -1L
                        val progressBase = EpgImportProgress(operation, EpgImportStage.CONNECTING, index + 1, urls.size)
                        cache.report(progressBase)
                        val matched = hashSetOf<String>()
                        val declared = linkedMapOf<String, XmltvChannel>()
                        var metadataChars = 0L
                        var batch = ArrayList<EpgProgrammeRow>(4000)
                        var batchChars = 0L
                        var batches = 0 // writer thread only
                        val writer = EpgBatchWriter<EpgProgrammeRow>({ continuation.isActive }) { rows ->
                            if (++batches % 16 == 1 && spool?.usableSpace?.let { it < 128L * 1024 * 1024 } == true)
                                throw XmltvLoadException(XmltvFailure.STORAGE)
                            try { cache.append(rows) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { throw XmltvLoadException(XmltvFailure.STORAGE) }
                        }
                        fun flush() {
                            if (batch.isEmpty()) return
                            val transferred = batch
                            batch = ArrayList(4000)
                            batchChars = 0
                            writer.submit(transferred)
                        }
                        try {
                            val stats = load.execute(remainingIds, start, end, if (input.shared) 0 else input.shiftMinutes,
                                onProgress = { p ->
                                    receivedBytes = p.receivedBytes
                                    contentBytes = p.contentBytes
                                    cache.report(progressBase.copy(stage = EpgImportStage.DOWNLOADING, bytes = receivedBytes,
                                        totalBytes = contentBytes, entries = written, channels = matched.size, httpCode = p.httpCode))
                                    EpgDiagnostics.event(DiagnosticEvent.EPG_HTTP_PROGRESS, DiagnosticField.OPERATION to operation,
                                        DiagnosticField.FEED to feed, DiagnosticField.HTTP_CODE to p.httpCode.toLong(),
                                        DiagnosticField.BYTES to p.receivedBytes, DiagnosticField.TOTAL_BYTES to p.contentBytes,
                                        DiagnosticField.ELAPSED_MS to feedElapsed())
                                }, spoolDirectory = spool, onDownloaded = { duration ->
                                    downloadMs = duration
                                    cache.report(progressBase.copy(stage = EpgImportStage.PARSING, bytes = receivedBytes,
                                        totalBytes = contentBytes, httpCode = 200))
                                    EpgDiagnostics.event(DiagnosticEvent.EPG_DOWNLOAD_DONE, DiagnosticField.OPERATION to operation,
                                        DiagnosticField.FEED to feed, DiagnosticField.BYTES to receivedBytes,
                                        DiagnosticField.DOWNLOAD_MS to duration)
                                }, onChannel = { c ->
                                    if (c.id !in covered && c.id !in declared) {
                                        metadataChars += c.id.length + c.names.sumOf { it.length }.toLong() + (c.icon?.length ?: 0)
                                        if (metadataChars > 8_000_000L) throw IllegalStateException("EPG channel metadata limit")
                                        declared[c.id] = c
                                    }
                                }) { p ->
                                if (p.channelId in covered) return@execute
                                matched.add(p.channelId)
                                val id = PlaylistIdentity.digest("xmltv.v1", p.channelId, p.startMs.toString(),
                                    p.endMs.toString(), p.title)
                                batch.add(EpgProgrammeRow(scope, generation, p.channelId, p.startMs,
                                    id, p.endMs, p.title, p.description, p.catchupId))
                                written++
                                batchChars += p.title.length + (p.description?.length ?: 0) + p.channelId.length + (p.catchupId?.length ?: 0)
                                if (batch.size >= 4000 || batchChars >= 2_000_000L) flush()
                                val nowNs = System.nanoTime()
                                if (nowNs - lastParseLog >= 2_000_000_000L) {
                                    lastParseLog = nowNs
                                    cache.report(progressBase.copy(stage = EpgImportStage.PARSING, bytes = receivedBytes,
                                        totalBytes = contentBytes, entries = written, channels = matched.size, httpCode = 200))
                                    EpgDiagnostics.event(DiagnosticEvent.EPG_PARSE_PROGRESS, DiagnosticField.OPERATION to operation,
                                        DiagnosticField.FEED to feed, DiagnosticField.ENTRIES to written,
                                        DiagnosticField.CHANNELS to matched.size.toLong(),
                                        DiagnosticField.PARSE_MS to (feedElapsed() - downloadMs).coerceAtLeast(0),
                                        DiagnosticField.STORAGE_MS to (writer.storageNs / 1_000_000L),
                                        DiagnosticField.QUEUE_WAIT_MS to (writer.waitNs / 1_000_000L),
                                        DiagnosticField.WRITTEN to writer.written,
                                        DiagnosticField.ELAPSED_MS to feedElapsed())
                                }
                            }
                            total += stats.emitted
                            remainingIds?.removeAll(matched)
                            covered.addAll(matched)
                            flush()
                            writer.finish()
                            run {
                                val names = ArrayList<EpgChannelNameRow>(500)
                                for (id in matched) {
                                    if (!continuation.isActive) throw CancellationException("EPG canceled")
                                    // Every channel with programmes is searchable by raw ID, even without a declaration.
                                    val metadata = declared[id]
                                    val aliases = if (input.shared) metadata?.names.orEmpty() else emptyList()
                                    val icon = ArtworkPolicy.url(metadata?.icon)
                                    if (!input.shared && icon == null) continue
                                    names.add(EpgChannelNameRow(scope, generation, id, "", id, icon, feedPriority = index))
                                    aliases.forEach { label ->
                                        val normalized = GuideChannelNames.normalize(label)
                                        if (normalized.isNotEmpty()) names.add(EpgChannelNameRow(scope, generation, id, normalized, label, feedPriority = index))
                                    }
                                    if (names.size >= 500) { cache.appendNames(names); names.clear() }
                                }
                                if (names.isNotEmpty()) cache.appendNames(names)
                            }
                            cache.report(progressBase.copy(stage = EpgImportStage.PARSING, bytes = receivedBytes,
                                totalBytes = contentBytes, entries = written, channels = matched.size, httpCode = 200))
                            EpgDiagnostics.event(DiagnosticEvent.EPG_FEED_DONE, DiagnosticField.OPERATION to operation,
                                DiagnosticField.FEED to feed, DiagnosticField.ENTRIES to written,
                                DiagnosticField.SCANNED to stats.scanned.toLong(), DiagnosticField.SKIPPED to stats.skipped.toLong(),
                                DiagnosticField.CHANNELS to matched.size.toLong(), DiagnosticField.BYTES to receivedBytes,
                                DiagnosticField.DOWNLOAD_MS to downloadMs, DiagnosticField.PARSE_MS to (feedElapsed() - downloadMs).coerceAtLeast(0),
                                DiagnosticField.STORAGE_MS to (writer.storageNs / 1_000_000L),
                                DiagnosticField.QUEUE_WAIT_MS to (writer.waitNs / 1_000_000L),
                                DiagnosticField.WRITTEN to writer.written,
                                DiagnosticField.ELAPSED_MS to feedElapsed())
                        } catch (e: Exception) {
                            // Ensure diagnostics reflect completed writes and no writer survives failure.
                            writer.close()
                            if (e !is CancellationException) EpgDiagnostics.event(DiagnosticEvent.EPG_FEED_FAILED,
                                DiagnosticField.OPERATION to operation, DiagnosticField.FEED to feed,
                                DiagnosticField.HTTP_CODE to ((e as? XmltvLoadException)?.httpCode?.toLong() ?: 0L),
                                DiagnosticField.ERROR_CODE to ((e as? XmltvLoadException)?.reason?.code?.toLong() ?: 0L),
                                DiagnosticField.ENTRIES to written, DiagnosticField.BYTES to receivedBytes,
                                DiagnosticField.DOWNLOAD_MS to downloadMs,
                                DiagnosticField.PARSE_MS to if (downloadMs > 0) (feedElapsed() - downloadMs).coerceAtLeast(0) else 0L,
                                DiagnosticField.STORAGE_MS to (writer.storageNs / 1_000_000L),
                                DiagnosticField.QUEUE_WAIT_MS to (writer.waitNs / 1_000_000L),
                                DiagnosticField.WRITTEN to writer.written,
                                DiagnosticField.ELAPSED_MS to feedElapsed())
                            throw e
                        } finally {
                            writer.close()
                            active.compareAndSet(load, null)
                            load.cancel()
                        }
                    }
                    total
                }
                continuation.resumeWith(result)
            }
            val context = currentCoroutineContext()
            context.ensureActive()
            val fresh = currentInput(ref, requested) ?: throw CatalogChanged()
            if (fresh.fingerprint(ref) != fingerprint || fresh.ids != input.ids || fresh.shiftMinutes != input.shiftMinutes) throw CatalogChanged()
            // An empty refresh must not replace an already usable snapshot.
            if (emitted == 0 && (input.shared || old != null)) throw EmptyEpgImport()
            cache.report(EpgImportProgress(operation, EpgImportStage.PUBLISHING, feeds = urls.size,
                entries = emitted.toLong()))
            val countStarted = System.nanoTime()
            val published = cache.storedStats(scope, generation)
            val countMs = (System.nanoTime() - countStarted) / 1_000_000L
            context.ensureActive()
            val snapshot = EpgSnapshot(scope, snapshotFingerprint, generation, start, end, clock(),
                published.entries, published.channels, published.firstMs, published.lastMs,
                if (input.shared) cache.bindingRevision(scope, generation) { context.ensureActive() } else null)
            val publishStarted = System.nanoTime()
            cache.publish(snapshot, notify = singleFeed == null) { context.ensureActive() }
            val publishMs = (System.nanoTime() - publishStarted) / 1_000_000L
            EpgDiagnostics.event(if (singleFeed == null) DiagnosticEvent.EPG_PUBLISH else DiagnosticEvent.EPG_FEED_PUBLISH,
                DiagnosticField.OPERATION to operation, DiagnosticField.FEED to (singleFeed?.plus(1)?.toLong() ?: 0L),
                DiagnosticField.ENTRIES to published.entries, DiagnosticField.CHANNELS to published.channels.toLong(),
                DiagnosticField.EMITTED to emitted.toLong(), DiagnosticField.PUBLISH_MS to publishMs,
                DiagnosticField.COUNT_MS to countMs)
            return snapshot
        } finally {
            cache.discard(scope, generation)
        }
    }
}
