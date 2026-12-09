package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Small shared native schedule cache. No credentials, URLs or player links.
 * Day requests are serialized to avoid a burst of simultaneous portal calls.
 * The catalogue generation prevents reuse after re-import or source edit. */
internal class StalkerGuideCache(private val clock: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private data class Key(val source: String, val generation: String, val channel: String, val day: Long)
    private data class Entry(val loaded: Long, val rows: List<StalkerApi.EpgEntry>)
    private val lock = Any()
    private val fetchLock = Mutex()
    private val days = LinkedHashMap<Key, Entry>(64, .75f, true)
    private var count = 0
    private var epoch = 0L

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
        val result = rows.distinctBy { Triple(it.id, it.startMs, it.endMs) }
            .filter { it.startMs + offset >= 0L && it.startMs + offset < window.endMs &&
                it.endMs + offset > window.startMs }
            .sortedBy { it.startMs }.take(512).map {
                GuideProgramme(key, PlaylistIdentity.digest("stalker.epg.v1", it.id, it.startMs.toString()),
                    it.startMs + offset, it.endMs + offset, it.title, it.description,
                    if (it.archived) it.id else null)
            }
        return GuideSchedule(key, result)
    }

    fun cached(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int): GuideSchedule? {
        val rows = dayKeys(ref, channel, window, shift).map { read(it) ?: return null }.flatten()
        return combine(ref, rows, window, shift)
    }

    suspend fun load(ref: PlaylistRef, channel: String, window: GuideWindow, shift: Int,
                     api: StalkerApi, force: Boolean): GuideSchedule {
        val keys = dayKeys(ref, channel, window, shift)
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val rows = ArrayList<StalkerApi.EpgEntry>()
        for (key in keys) {
            val part = fetchLock.withLock {
                if (!force) read(key)?.let { return@withLock it }
                val version = synchronized(lock) { epoch }
                val loaded = api.epgDay(channel, formatter.format(Date(key.day * 86_400_000L)))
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
        return combine(ref, rows, window, shift)
    }

    fun clear(source: String?) = synchronized(lock) {
        epoch++
        val keys = days.keys.filter { source == null || it.source == source }
        for (key in keys) count -= days.remove(key)?.rows?.size ?: 0
    }
}
