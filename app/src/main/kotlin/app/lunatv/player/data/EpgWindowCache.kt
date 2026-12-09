package app.lunatv.player.data

/** Small generation-keyed RAM cache for programme rows in recent visible windows.
 * Descriptions count toward a conservative estimated weight. No full-guide preload. */
internal class EpgWindowCache(private val maxBytes: Long = 2L * 1024 * 1024) {
    data class Key(val source: String, val generation: String, val channel: String, val from: Long, val to: Long)
    private data class Entry(val rows: List<EpgProgrammeRow>, val bytes: Long)
    data class Stats(val hits: Long, val misses: Long, val bytes: Long)
    private val entries = LinkedHashMap<Key, Entry>(64, .75f, true)
    private var bytes = 0L
    private var hits = 0L
    private var misses = 0L
    private fun eligible(key: Key) = key.to > key.from && key.to - key.from <= 3L * 3600000L

    @Synchronized fun get(key: Key): List<EpgProgrammeRow>? {
        if (!eligible(key)) return null
        val value = entries[key]
        if (value == null) misses++ else hits++
        return value?.rows
    }
    @Synchronized fun put(key: Key, rows: List<EpgProgrammeRow>) {
        if (!eligible(key)) return
        val weight = 256L + rows.sumOf {
            160L + 2L * (it.programmeId.length + it.title.length +
                (it.description?.length ?: 0) + (it.catchupId?.length ?: 0))
        }
        if (weight > maxBytes) return
        entries.remove(key)?.let { bytes -= it.bytes }
        entries[key] = Entry(rows, weight)
        bytes += weight
        while (bytes > maxBytes || entries.size > 256) bytes -= entries.remove(entries.keys.first())!!.bytes
    }
    @Synchronized fun clear() { entries.clear(); bytes = 0L }
    @Synchronized fun stats() = Stats(hits, misses, bytes)
}
