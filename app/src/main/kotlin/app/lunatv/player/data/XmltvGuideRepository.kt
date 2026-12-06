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

internal class GuideInput(val url: String, val shiftMinutes: Int, val ids: Map<GuideChannelKey, String>) {
    fun fingerprint(ref: PlaylistRef) = PlaylistIdentity.digest(
        "epg.cache.v1", ref.sourceId, ref.generation, url, shiftMinutes.toString())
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
    private val clock: () -> Long = System::currentTimeMillis
) : GuideRepository {
    private val refs by lazy { channels.associate { GuideChannelKey.live(it) to it.ref } }
    private val loader = XmltvHttpLoader(XmltvHttpLimits(
        xml = XmltvLimits(maxMatched = 500_000, maxTextChars = 2048)
    ))
    private val refresh = AtomicBoolean()
    private val mutableStatus = MutableStateFlow(GuideCacheStatus.READY)
    val status = mutableStatus.asStateFlow()
    fun requestRefresh() { refresh.set(true) }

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
                val snapshot = ensureSnapshot(first, requested, input, window, refresh.getAndSet(false))
                channels.map { channel ->
                    val id = input.ids[channel]
                    val rows = if (id == null) emptyList() else cache.programmes(snapshot, id, window.startMs, window.endMs)
                    GuideSchedule(channel, rows.map {
                        GuideProgramme(channel, it.programmeId, it.startMs, it.endMs, it.title, it.description)
                    })
                }.let { GuidePolicy.validate(channels, it) }
            }
        }

    /** Source-wide refresh without constructing a catalog index or reading UI schedules. */
    suspend fun refreshSource(source: CatalogSource) = withContext(Dispatchers.IO) {
        // Only used to resolve source configuration against the published generation.
        val ref = PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe")
        val requested = listOf(ref)
        val now = clock()
        val window = GuideWindow(now, now + 2 * 3600000L)
        cache.mutex.withLock {
            val input = reader.guideInput(requested) ?: return@withLock
            ensureSnapshot(ref, requested, input, window, false)
            Unit
        }
    }

    private suspend fun ensureSnapshot(
        first: PlaylistRef, requested: List<PlaylistRef>, input: GuideInput,
        window: GuideWindow, force: Boolean
    ): EpgSnapshot {
        val fingerprint = input.fingerprint(first)
        val old = cache.snapshot(first.sourceId)?.takeIf {
            it.covers(fingerprint, window.startMs, window.endMs)
        }
        return if (!force && cache.backoff(first.sourceId, fingerprint)) {
            mutableStatus.value = GuideCacheStatus.STALE
            old ?: throw IllegalStateException("EPG retry deferred")
        } else if (!force && old?.fresh(clock()) == true) {
            mutableStatus.value = GuideCacheStatus.READY
            old
        } else {
            mutableStatus.value = GuideCacheStatus.UPDATING
            try {
                val updated = import(first, requested, input, fingerprint, window,
                    cache.snapshot(first.sourceId)?.takeIf { it.fingerprint == fingerprint })
                cache.succeeded(first.sourceId)
                mutableStatus.value = GuideCacheStatus.READY
                updated
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val fresh = reader.guideInput(requested) ?: throw CatalogChanged()
                if (fresh.fingerprint(first) != fingerprint || fresh.ids != input.ids) throw CatalogChanged()
                cache.failed(first.sourceId, fingerprint)
                if (old == null) throw e
                mutableStatus.value = GuideCacheStatus.STALE
                old
            }
        }
    }

    private suspend fun import(
        ref: PlaylistRef, requested: List<PlaylistRef>, input: GuideInput,
        fingerprint: String, window: GuideWindow, old: EpgSnapshot?
    ): EpgSnapshot {
        val day = 86_400_000L
        val now = clock()
        val anchor = if (window.startMs >= now - 8 * day && window.endMs <= now + 8 * day) now else window.startMs
        val start = (anchor - 8 * day).coerceAtLeast(0)
        val end = anchor + 8 * day
        val ids = reader.guideIds(ref)
        val generation = cache.begin(ref.sourceId)
        val load = loader.newLoad(input.url)
        try {
            val emitted = if (ids.isEmpty()) 0 else suspendCancellableCoroutine<Int> { continuation ->
                continuation.invokeOnCancellation { load.cancel() }
                val result = runCatching {
                    val batch = ArrayList<EpgProgrammeRow>(500)
                    fun flush() {
                        if (batch.isEmpty()) return
                        if (!continuation.isActive) throw CancellationException("EPG canceled")
                        cache.append(batch)
                        batch.clear()
                    }
                    val result = load.execute(ids, start, end, input.shiftMinutes) { p ->
                        val id = PlaylistIdentity.digest("xmltv.v1", p.channelId, p.startMs.toString(),
                            p.endMs.toString(), p.title)
                        batch.add(EpgProgrammeRow(ref.sourceId, generation, p.channelId, p.startMs,
                            id, p.endMs, p.title, p.description))
                        if (batch.size >= 500) flush()
                    }
                    flush()
                    result.emitted
                }
                continuation.resumeWith(result)
            }
            val context = currentCoroutineContext()
            context.ensureActive()
            val fresh = reader.guideInput(requested) ?: throw CatalogChanged()
            if (fresh.fingerprint(ref) != fingerprint || fresh.ids != input.ids) throw CatalogChanged()
            // An empty refresh must not replace an already usable snapshot.
            if (emitted == 0 && old != null) throw IllegalStateException("Empty EPG refresh")
            val snapshot = EpgSnapshot(ref.sourceId, fingerprint, generation, start, end, clock())
            cache.publish(snapshot) { context.ensureActive() }
            return snapshot
        } finally {
            load.cancel()
            cache.discard(ref.sourceId, generation)
        }
    }
}
