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

internal class GuideInput(val urls: List<String>, val shiftMinutes: Int, val ids: Map<GuideChannelKey, String>,
                          val shared: Boolean = false, val names: Map<GuideChannelKey, List<String>> = emptyMap()) {
    val offsetMs get() = if (shared) shiftMinutes * 60_000L else 0L
    fun scope(ref: PlaylistRef?): String = if (shared) GLOBAL_EPG_SCOPE else requireNotNull(ref).sourceId
    fun fingerprint(ref: PlaylistRef?): String =
        if (shared) PlaylistIdentity.digest("epg.global.v1", *urls.toTypedArray())
        else requireNotNull(ref).let { PlaylistIdentity.digest("epg.cache.v2", it.sourceId, it.generation,
            shiftMinutes.toString(), *urls.toTypedArray()) }
    fun rawWindow(window: GuideWindow) = GuideWindow(
        (window.startMs - offsetMs).coerceAtLeast(0),
        (window.endMs - offsetMs).coerceAtLeast(1))
    override fun toString() = "GuideInput(redacted)"
}

internal enum class GuideCacheStatus { READY, UPDATING, STALE, NO_SOURCE }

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
    private val refs by lazy { channels.associate { GuideChannelKey.live(it) to it.ref } }
    private val refresh = AtomicBoolean()
    private val mutableStatus = MutableStateFlow(GuideCacheStatus.READY)
    val status = mutableStatus.asStateFlow()
    fun requestRefresh() { refresh.set(true) }
    val cacheRevision = cache.revision

    /** Null means no compatible published window. Empty schedules are a valid cached result. */
    suspend fun cachedSchedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule>? =
        withContext(Dispatchers.IO) {
            require(channels.size <= 50 && channels.distinct().size == channels.size)
            if (channels.isEmpty()) return@withContext emptyList()
            val requested = channels.map { refs[it] ?: throw CatalogChanged() }
            val first = requested.first()
            val input = reader.guideInput(requested)
            if (input == null) {
                mutableStatus.value = GuideCacheStatus.NO_SOURCE
                return@withContext channels.map { GuideSchedule(it, emptyList()) }
            }
            val raw = input.rawWindow(window)
            val result = cache.readSchedules(input.scope(first), input.fingerprint(first), raw.startMs, raw.endMs,
                channels, input, mappings()) ?: return@withContext null
            currentCoroutineContext().ensureActive()
            val fresh = reader.guideInput(requested) ?: throw CatalogChanged()
            if (fresh.fingerprint(first) != input.fingerprint(first) || fresh.ids != input.ids ||
                fresh.shiftMinutes != input.shiftMinutes || fresh.names != input.names) throw CatalogChanged()
            GuidePolicy.validate(channels, result.second)
        }

    override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule> =
        withContext(Dispatchers.IO) {
            require(channels.size <= 50 && channels.distinct().size == channels.size)
            if (channels.isEmpty()) return@withContext emptyList()
            val requested = channels.map { refs[it] ?: throw CatalogChanged() }
            val first = requested.first()
            cache.mutex.withLock {
                val input = reader.guideInput(requested)
                if (input == null) {
                    mutableStatus.value = GuideCacheStatus.NO_SOURCE
                    return@withLock channels.map { GuideSchedule(it, emptyList()) }
                }
                val raw = input.rawWindow(window)
                ensureSnapshot(first, requested, input, raw, refresh.getAndSet(false))
                val rows = cache.readSchedules(input.scope(first), input.fingerprint(first), raw.startMs, raw.endMs,
                    channels, input, mappings()) ?: throw CatalogChanged()
                GuidePolicy.validate(channels, rows.second)
            }
        }

    /** Source-wide refresh without constructing a catalog index or reading UI schedules. */
    suspend fun refreshSource(source: CatalogSource, force: Boolean = false): GuideCacheStatus = withContext(Dispatchers.IO) {
        // Only used to resolve source configuration against the published generation.
        val ref = PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe")
        val requested = listOf(ref)
        val now = clock()
        val window = GuideWindow(now, now + 2 * 3600000L)
        cache.mutex.withLock {
            val input = reader.guideInput(requested) ?: return@withLock GuideCacheStatus.NO_SOURCE
            ensureSnapshot(ref, requested, input, window, force)
            mutableStatus.value
        }
    }

    /** Download the global guide even when no playlist has been added. */
    suspend fun refreshGlobal(force: Boolean = false): GuideCacheStatus = withContext(Dispatchers.IO) {
        cache.mutex.withLock {
            val input = reader.globalGuideInput() ?: return@withLock GuideCacheStatus.NO_SOURCE
            val now = clock()
            ensureSnapshot(null, emptyList(), input, GuideWindow(now, now + 7200000L), force)
            mutableStatus.value
        }
    }

    private suspend fun currentInput(ref: PlaylistRef?, requested: List<PlaylistRef>): GuideInput? =
        if (ref == null) reader.globalGuideInput() else reader.guideInput(requested)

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
        return if (!force && cache.backoff(scope, fingerprint)) {
            mutableStatus.value = GuideCacheStatus.STALE
            old ?: throw IllegalStateException("EPG retry deferred")
        } else if (!force && old?.fresh(clock(), prefs.refreshMs) == true) {
            mutableStatus.value = GuideCacheStatus.READY
            old
        } else {
            mutableStatus.value = GuideCacheStatus.UPDATING
            try {
                val updated = import(first, requested, input, fingerprint, window,
                    cache.snapshot(scope)?.takeIf { it.fingerprint == fingerprint })
                cache.succeeded(scope)
                mutableStatus.value = GuideCacheStatus.READY
                updated
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
        ref: PlaylistRef?, requested: List<PlaylistRef>, input: GuideInput,
        fingerprint: String, window: GuideWindow, old: EpgSnapshot?
    ): EpgSnapshot {
        val day = 86_400_000L
        val now = clock()
        val anchor = if (window.startMs >= now - 8 * day && window.endMs <= now + 8 * day) now else window.startMs
        val start = (anchor - 8 * day).coerceAtLeast(0)
        val end = anchor + 8 * day
        val scope = input.scope(ref)
        val ids = if (input.shared) null else reader.guideIds(requireNotNull(ref))
        val generation = cache.begin(scope)
        try {
            val emitted = if (ids?.isEmpty() == true) 0 else suspendCancellableCoroutine<Int> { continuation ->
                val active = java.util.concurrent.atomic.AtomicReference<XmltvHttpLoad?>()
                continuation.invokeOnCancellation { active.get()?.cancel() }
                val result = runCatching {
                    val batch = ArrayList<EpgProgrammeRow>(500)
                    fun flush() {
                        if (batch.isEmpty()) return
                        if (!continuation.isActive) throw CancellationException("EPG canceled")
                        cache.append(batch)
                        batch.clear()
                    }
                    val remainingIds = ids?.toMutableSet()
                    val covered = hashSetOf<String>()
                    val started = System.nanoTime()
                    var total = 0
                    // Earlier feeds own a channel if they provide at least one programme in the
                    // import window. Later feeds fill only missing channels, never interleave schedules.
                    // All needed feeds must finish successfully before publishing the generation.
                    for (url in input.urls) {
                        if (remainingIds?.isEmpty() == true) break
                        if (!continuation.isActive) throw CancellationException("EPG canceled")
                        val elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                        val remainingTime = 300_000L - elapsed
                        if (remainingTime <= 0 || total >= 500_000)
                            throw IllegalStateException("EPG aggregate limit")
                        val load = XmltvHttpLoader(XmltvHttpLimits(totalTimeoutMs = remainingTime,
                            xml = XmltvLimits(maxMatched = 500_000 - total, maxTextChars = 2048))).newLoad(url)
                        active.set(load)
                        if (!continuation.isActive) load.cancel()
                        val matched = hashSetOf<String>()
                        val declared = linkedMapOf<String, List<String>>()
                        var metadataChars = 0L
                        try {
                            val stats = load.execute(remainingIds, start, end, if (input.shared) 0 else input.shiftMinutes,
                                onChannel = { c ->
                                    if (input.shared && c.id !in covered && c.id !in declared) {
                                        metadataChars += c.id.length + c.names.sumOf { it.length }.toLong()
                                        if (metadataChars > 8_000_000L) throw IllegalStateException("EPG channel metadata limit")
                                        declared[c.id] = c.names
                                    }
                                }) { p ->
                                if (p.channelId in covered) return@execute
                                matched.add(p.channelId)
                                val id = PlaylistIdentity.digest("xmltv.v1", p.channelId, p.startMs.toString(),
                                    p.endMs.toString(), p.title)
                                batch.add(EpgProgrammeRow(scope, generation, p.channelId, p.startMs,
                                    id, p.endMs, p.title, p.description))
                                if (batch.size >= 500) flush()
                            }
                            total += stats.emitted
                            remainingIds?.removeAll(matched)
                            covered.addAll(matched)
                            flush()
                            if (input.shared) {
                                val names = ArrayList<EpgChannelNameRow>(500)
                                for (id in matched) {
                                    if (!continuation.isActive) throw CancellationException("EPG canceled")
                                    // Every channel with programmes is searchable by raw ID, even without a declaration.
                                    val aliases = declared[id].orEmpty()
                                    names.add(EpgChannelNameRow(scope, generation, id, "", id))
                                    aliases.forEach { label ->
                                        val normalized = GuideChannelNames.normalize(label)
                                        if (normalized.isNotEmpty()) names.add(EpgChannelNameRow(scope, generation, id, normalized, label))
                                    }
                                    if (names.size >= 500) { cache.appendNames(names); names.clear() }
                                }
                                if (names.isNotEmpty()) cache.appendNames(names)
                            }
                        } finally {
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
            if (emitted == 0 && old != null) throw IllegalStateException("Empty EPG refresh")
            val snapshot = EpgSnapshot(scope, fingerprint, generation, start, end, clock())
            cache.publish(snapshot) { context.ensureActive() }
            return snapshot
        } finally {
            cache.discard(scope, generation)
        }
    }
}
