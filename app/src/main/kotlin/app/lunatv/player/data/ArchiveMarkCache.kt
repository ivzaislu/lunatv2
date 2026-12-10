package app.lunatv.player.data

import app.lunatv.core.GuideProgramme
import app.lunatv.core.PlaylistIdentity

/** Bounded process-local memo of static URL validity. No raw metadata or programme retained. */
internal class ArchiveMarkCache(private val capacity: Int = 4096) {
    init { require(capacity in 1..8192) }
    private data class Key(val scope: String, val start: Long, val end: Long, val archiveId: String?)
    private val entries = LinkedHashMap<Key, Boolean>(16, 0.75f, true)

    fun clear() = synchronized(entries) { entries.clear() }

    fun getOrCompute(scope: String, programme: GuideProgramme, resolve: () -> Boolean): Boolean {
        val key = Key(scope, programme.startMs, programme.endMs,
            programme.catchupId?.let { PlaylistIdentity.digest("archive.mark.id.v1", it) })
        synchronized(entries) { entries[key]?.let { return it } }
        val value = resolve()
        synchronized(entries) {
            entries[key] = value
            while (entries.size > capacity) {
                val it = entries.entries.iterator()
                it.next()
                it.remove()
            }
        }
        return value
    }
}
