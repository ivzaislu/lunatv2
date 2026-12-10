package app.lunatv.player.data

/** Bounded generation-keyed RAM cache for programme rows. Complete coverage
 * is independent of the requested viewport. A capped (512-row) answer is
 * reusable only for the exact query, never as proof of interval coverage. */
internal class EpgWindowCache(private val maxBytes: Long = 2L * 1024 * 1024) {
    data class Key(val source: String, val generation: String, val channel: String, val from: Long, val to: Long) {
        fun sameChannel(other: Key) = source == other.source && generation == other.generation && channel == other.channel
    }
    data class Range(val from: Long, val to: Long)
    data class Plan(val rows: List<EpgProgrammeRow>, val missing: List<Range>)
    private data class Entry(val rows: List<EpgProgrammeRow>, val bytes: Long)
    data class Stats(val hits: Long, val misses: Long, val bytes: Long)
    private val entries = LinkedHashMap<Key, Entry>(64, .75f, true)
    private var bytes = 0L
    private var hits = 0L
    private var misses = 0L
    private fun eligible(key: Key) = key.to > key.from && key.to - key.from <= 26L * 3600000L

    /** Half-open intervals, including programmes crossing a boundary.
     * Merge using the database primary key and query ordering. */
    fun merge(key: Key, parts: List<List<EpgProgrammeRow>>): List<EpgProgrammeRow> =
        parts.asSequence().flatten().filter { it.startMs < key.to && it.endMs > key.from }
            .distinctBy { it.startMs to it.programmeId }
            .sortedWith(compareBy<EpgProgrammeRow> { it.startMs }.thenBy { it.endMs }.thenBy { it.programmeId })
            .take(512).toList()

    @Synchronized fun plan(key: Key): Plan {
        val whole = Plan(emptyList(), listOf(Range(key.from, key.to)))
        if (!eligible(key)) return whole
        entries[key]?.let { hits++; return Plan(it.rows, emptyList()) }
        val candidates = entries.entries.filter { (k, v) ->
            k.sameChannel(key) && k.from < key.to && k.to > key.from && v.rows.size < 512
        }.map { it.key }.sortedBy { it.from }
        if (candidates.isEmpty()) { misses++; return whole }
        val gaps = ArrayList<Range>()
        val parts = ArrayList<List<EpgProgrammeRow>>()
        var cursor = key.from
        for (candidate in candidates) {
            val value = entries[candidate] ?: continue
            if (candidate.to <= cursor) continue
            if (candidate.from > cursor) gaps.add(Range(cursor, candidate.from))
            parts.add(value.rows)
            cursor = maxOf(cursor, candidate.to)
            if (cursor >= key.to) break
        }
        if (cursor < key.to) gaps.add(Range(cursor, key.to))
        // Fragmented coverage is cheaper to read once. Bound SQL fan-out even
        // after many unrelated historical window visits.
        if (gaps.size > 2) { misses++; return whole }
        if (gaps.isEmpty()) hits++ else misses++
        return Plan(merge(key, parts), gaps)
    }

    fun get(key: Key): List<EpgProgrammeRow>? = plan(key).let { if (it.missing.isEmpty()) it.rows else null }

    private fun weight(rows: List<EpgProgrammeRow>) = 256L + rows.sumOf {
        160L + 2L * (it.programmeId.length + it.title.length +
            (it.description?.length ?: 0) + (it.catchupId?.length ?: 0))
    }

    @Synchronized fun put(key: Key, rows: List<EpgProgrammeRow>) {
        if (!eligible(key) || weight(rows) > maxBytes) return
        var combinedKey = key
        var combinedRows = rows
        // Coalesce overlapping/adjacent complete windows if the union stays
        // within the existing row/byte bounds. Do not retain duplicate copies.
        if (rows.size < 512) {
            val candidates = entries.keys.filter { it.sameChannel(key) }
            for (candidate in candidates) {
                val previous = entries[candidate] ?: continue
                if (previous.rows.size >= 512 || candidate.from > combinedKey.to || candidate.to < combinedKey.from) continue
                val union = key.copy(from = minOf(combinedKey.from, candidate.from), to = maxOf(combinedKey.to, candidate.to))
                if (!eligible(union)) continue
                val merged = merge(union, listOf(combinedRows, previous.rows))
                if (merged.size >= 512 || weight(merged) > maxBytes) continue
                combinedKey = union
                combinedRows = merged
            }
            entries.keys.filter { it.sameChannel(key) && it.from >= combinedKey.from && it.to <= combinedKey.to }
                .forEach { old -> bytes -= entries.remove(old)!!.bytes }
        }
        val cost = weight(combinedRows)
        entries.remove(combinedKey)?.let { bytes -= it.bytes }
        entries[combinedKey] = Entry(combinedRows, cost)
        bytes += cost
        while (bytes > maxBytes || entries.size > 256) bytes -= entries.remove(entries.keys.first())!!.bytes
    }
    @Synchronized fun clear() { entries.clear(); bytes = 0L }
    @Synchronized fun stats() = Stats(hits, misses, bytes)
}
