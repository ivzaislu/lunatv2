package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Small shared native schedule cache. No credentials, URLs or player links.
 * Day requests are serialized to avoid a burst of simultaneous portal calls.
 * The catalogue generation prevents reuse after re-import or source edit. */
internal class StalkerGuideCache(private val disk: NativeGuideDisk? = null,
                                 private val clock: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private data class Key(val source: String, val generation: String, val channel: String, val day: Long)
    private data class Entry(val loaded: Long, val rows: List<StalkerApi.EpgEntry>)
    private val lock = Any()
    private val fetchLock = Mutex()
    private val days = LinkedHashMap<Key, Entry>(64, .75f, true)
    private var count = 0
    private var epoch = 0L
    private data class Scope(val source: String, val generation: String)
    private data class Channel(val scope: Scope, val channel: String)
    private data class Bulk(val loaded: Long, val rows: Map<String, List<StalkerApi.EpgEntry>>,
                            val ttl: Long, val failure: ProviderFailure? = null)
    private data class Short(val loaded: Long, val rows: List<StalkerApi.EpgEntry>,
                             val ttl: Long, val failure: ProviderFailure? = null)
    private fun transient(reason: ProviderFailure) = reason in setOf(ProviderFailure.AUTHENTICATION,
        ProviderFailure.RATE_LIMIT, ProviderFailure.NETWORK)
    private val bulk = LinkedHashMap<Scope, Bulk>(2, .75f, true)
    private val short = LinkedHashMap<Channel, Short>(64, .75f, true)
    private fun scope(ref: PlaylistRef) = Scope(ref.sourceId, ref.generation)
    private fun bulkEntry(ref: PlaylistRef): Bulk? = synchronized(lock) {
        bulk[scope(ref)]?.takeIf { clock() - it.loaded in 0L until it.ttl }
    }
    private fun shortEntry(ref: PlaylistRef, channel: String): Short? = synchronized(lock) {
        short[Channel(scope(ref), channel)]?.takeIf { clock() - it.loaded in 0L until it.ttl }
    }

    /** Only contiguous programme intervals prove coverage of a requested
     * window. Sparse bulk results cannot replace an authoritative day table. */
    private fun covered(rows: List<StalkerApi.EpgEntry>, window: GuideWindow, shift: Int): Boolean {
        var cursor = window.startMs
        val offset = shift * 60_000L
        for (row in rows) {
            if (row.endMs + offset <= cursor) continue
            if (row.startMs + offset > cursor) return false
            cursor = row.endMs + offset
            if (cursor >= window.endMs) return true
        }
        return false
    }

    private fun bulkSchedule(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int): GuideSchedule? {
        val rows = bulkEntry(ref)?.rows?.get(channel) ?: return null
        return if (covered(rows, window, shift)) combine(ref, rows, window, shift) else null
    }

    private suspend fun warmBulk(ref: PlaylistRef, api: StalkerApi) = fetchLock.withLock {
        bulkEntry(ref)?.let { entry ->
            entry.failure?.let { throw ProviderException(it) }
            return@withLock
        }
        val version = synchronized(lock) { epoch }
        val value = try { Bulk(clock(), api.bulkEpg().mapValues { (_, rows) -> rows.sortedBy { it.startMs } }, 600_000L) }
        catch (e: CancellationException) { throw e }
        catch (e: ProviderException) {
            // Access refusal must not fan out into many per-channel requests.
            Bulk(clock(), emptyMap(), 120_000L, e.reason.takeIf(::transient))
        }
        synchronized(lock) {
            if (epoch == version) {
                bulk[scope(ref)] = value
                while (bulk.size > 2) bulk.remove(bulk.keys.first())
            }
        }
        value.failure?.let { throw ProviderException(it) }
    }

    fun cachedNowNext(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int, allowDisk: Boolean = true): GuideSchedule? {
        val complete = cached(ref, channel, window, shift, allowDisk)
        if (complete?.programmes?.isNotEmpty() == true) return complete
        val rows = shortEntry(ref, channel)?.rows?.takeIf { it.isNotEmpty() }
            ?: bulkEntry(ref)?.rows?.get(channel) ?: (if (allowDisk) disk?.read(ref, channel) else null) ?: return complete
        return combine(ref, rows, window, shift)
    }

    suspend fun warmNowNext(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int,
                           api: StalkerApi): GuideSchedule? {
        // A disk hit is useful for display but does not suppress a network refresh.
        val known = cachedNowNext(ref, channel, window, shift, allowDisk = false)
        if (known?.programmes?.any { window.startMs in it.startMs until it.endMs } == true &&
            GuidePolicy.next(known, window.startMs) != null) return known
        return fetchLock.withLock {
            // A day/bulk request may have completed while this OSD request
            // was waiting for the common portal gate.
            val fresh = cachedNowNext(ref, channel, window, shift, allowDisk = false)
            if (fresh?.programmes?.any { window.startMs in it.startMs until it.endMs } == true &&
                GuidePolicy.next(fresh, window.startMs) != null) return@withLock fresh
            shortEntry(ref, channel)?.let {
                it.failure?.let { reason -> throw ProviderException(reason) }
                return@withLock if (it.rows.isEmpty()) known else combine(ref, it.rows, window, shift)
            }
            val version = synchronized(lock) { epoch }
            val value = try { Short(clock(), api.shortEpg(channel).sortedBy { it.startMs }, 120_000L) }
            catch (e: CancellationException) { throw e }
            catch (e: ProviderException) {
                Short(clock(), emptyList(), 120_000L, e.reason.takeIf(::transient))
            }
            synchronized(lock) {
                if (epoch == version) {
                    short[Channel(scope(ref), channel)] = value
                    while (short.size > 64) short.remove(short.keys.first())
                }
            }
            value.failure?.let { throw ProviderException(it) }
            if (value.rows.isEmpty()) known else combine(ref, value.rows, window, shift)
        }
    }

    private fun read(key: Key): List<StalkerApi.EpgEntry>? = synchronized(lock) {
        days[key]?.takeIf { clock() - it.loaded in 0L..600_000L }?.rows
    }

    private fun dayKeys(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int): List<Key> {
        val offset = shift * 60_000L
        val first = Math.floorDiv((window.startMs - offset).coerceAtLeast(0L), 86_400_000L)
        val last = Math.floorDiv((window.endMs - 1L - offset).coerceAtLeast(0L), 86_400_000L)
        // Previous day is necessary for programmes crossing midnight.
        return (maxOf(0L, first - 1)..last).map { Key(ref.sourceId, ref.generation, channel, it) }
    }

    private fun combine(ref: PlaylistRef, rows: List<StalkerApi.EpgEntry>, window: GuideWindow,
                        shift: Int): GuideSchedule {
        val key = GuideChannelKey(ref.sourceId, ref.stableId)
        val offset = shift * 60_000L
        // Filter before allocating deduplication keys or hashing programme IDs.
        val result = rows.asSequence().filter { it.startMs + offset >= 0L && it.startMs + offset < window.endMs &&
                it.endMs + offset > window.startMs }
            .distinctBy { Triple(it.id, it.startMs, it.endMs) }
            .sortedBy { it.startMs }.take(512).map {
                GuideProgramme(key, PlaylistIdentity.digest("stalker.epg.v1", it.id, it.startMs.toString()),
                    it.startMs + offset, it.endMs + offset, it.title, it.description,
                    if (it.archived) it.id else null)
            }.toList()
        return GuideSchedule(key, result)
    }

    fun cached(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int,
               allowDisk: Boolean = true): GuideSchedule? {
        val parts = dayKeys(ref, channel, window, shift).map { read(it) }
        if (parts.all { it != null }) return combine(ref, parts.filterNotNull().flatten(), window, shift)
        bulkSchedule(ref, channel, window, shift)?.let { return it }
        if (allowDisk) disk?.read(ref, channel)?.takeIf { covered(it, window, shift) }?.let {
            return combine(ref, it, window, shift)
        }
        return null
    }

    suspend fun load(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int,
                     api: StalkerApi, force: Boolean, preferBulk: Boolean = false): GuideSchedule {
        if (!force) {
            cached(ref, channel, window, shift, allowDisk = false)?.let { return it }
            if (preferBulk) {
                warmBulk(ref, api)
                bulkSchedule(ref, channel, window, shift)?.let { schedule ->
                    synchronized(lock) { bulkEntry(ref)?.rows?.get(channel)?.let { disk?.write(ref, channel, it) } }
                    return schedule
                }
            }
        }
        val versionAtStart = synchronized(lock) { epoch }
        val keys = dayKeys(ref, channel, window, shift)
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val rows = ArrayList<StalkerApi.EpgEntry>()
        for (key in keys) {
            val part = fetchLock.withLock {
                if (!force) read(key)?.let { return@withLock it }
                val version = synchronized(lock) { epoch }
                val loaded = api.epgDay(channel, formatter.format(Date(key.day * 86_400_000L))).sortedBy { it.startMs }
                synchronized(lock) {
                    if (epoch == version) {
                        count -= days.remove(key)?.rows?.size ?: 0
                        days[key] = Entry(clock(), loaded)
                        count += loaded.size
                        while (days.size > 128 || count > 8192) {
                            count -= days.remove(days.keys.first())!!.rows.size
                        }
                    }
                }
                loaded
            }
            rows.addAll(part)
        }
        synchronized(lock) {
            // Day tables are individually sorted; the previous day can
            // overlap the current one. Coverage needs chronological order.
            if (epoch == versionAtStart && covered(rows.sortedBy { it.startMs }, window, shift))
                disk?.write(ref, channel, rows)
        }
        return combine(ref, rows, window, shift)
    }

    /** Release native schedules without deleting the persistent guide cache. */
    fun trimMemory(): Unit = synchronized(lock) {
        epoch++
        days.clear()
        count = 0
        bulk.clear()
        short.clear()
        disk?.trimMemory()
    }

    fun clear(source: String?): Unit = synchronized(lock) {
        epoch++
        val keys = days.keys.filter { source == null || it.source == source }
        for (key in keys) count -= days.remove(key)?.rows?.size ?: 0
        bulk.keys.removeAll { source == null || it.source == source }
        short.keys.removeAll { source == null || it.scope.source == source }
        disk?.clear(source)
    }
}
