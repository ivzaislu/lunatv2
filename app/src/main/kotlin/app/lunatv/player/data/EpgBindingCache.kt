package app.lunatv.player.data

/** Accessed only under the EPG database transaction. Cache negative results too.
 * Generation and exact matching inputs are part of the identity; no channel URL
 * or time-window data is stored. The character and entry budgets bound memory
 * even with unusually long provider IDs. */
internal class EpgBindingCache(private val maxEntries: Int = 8192, private val maxChars: Long = 2_000_000L) {
    init { require(maxEntries > 0 && maxChars > 0) }
    private data class Key(val exact: String?, val names: List<String>, val manual: String?, val selection: String?)
    private data class Entry(val match: EpgMatch, val chars: Long)
    private val values = LinkedHashMap<Key, Entry>(16, 0.75f, true)
    private var generation: Pair<String, String>? = null
    private var chars = 0L
    var hits = 0L
        private set
    var misses = 0L
        private set
    val size get() = values.size

    fun clear() {
        values.clear()
        generation = null
        chars = 0
    }

    fun resolve(scope: String, revision: String, exact: String?, names: List<String>, manual: String?,
                selection: String? = null, compute: () -> EpgMatch): EpgMatch {
        val version = scope to revision
        if (generation != version) {
            clear()
            generation = version
        }
        // Never retain an arbitrary mutable caller list.
        val keyChars = (exact?.length ?: 0).toLong() + (manual?.length ?: 0) +
            names.sumOf { it.length.toLong() }
        val cacheable = names.size <= 8 && keyChars <= 16_384L && keyChars <= maxChars
        val key = if (cacheable) Key(exact, names.toList(), manual, selection) else null
        if (key != null) values[key]?.let { hits++; return it.match }
        misses++
        val match = compute()
        val weight = keyChars + (match.id?.length ?: 0) + 32
        if (key != null && weight <= maxChars) {
            val iterator = values.entries.iterator()
            while ((values.size >= maxEntries || chars + weight > maxChars) && iterator.hasNext()) {
                chars -= iterator.next().value.chars
                iterator.remove()
            }
            values[key] = Entry(match, weight)
            chars += weight
        }
        return match
    }
}
