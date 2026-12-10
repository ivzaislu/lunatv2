package app.lunatv.player.data

/** Accessed only under the EPG database transaction. Cache negative results too.
 * Generation and exact matching inputs are part of the identity; no channel URL
 * or time-window data is stored. The character and entry budgets bound memory
 * even with unusually long provider IDs. */
internal class EpgBindingCache(private val maxEntries: Int = 8192, private val maxChars: Long = 2_000_000L) {
    init { require(maxEntries > 0 && maxChars > 0) }
    private data class Key(val scope: String, val revision: String, val exact: String?,
                           val names: List<String>, val manual: String?, val selection: String?)
    private data class Entry(val match: EpgMatch, val chars: Long)
    private val values = LinkedHashMap<Key, Entry>(16, 0.75f, true)
    private var chars = 0L
    var hits = 0L
        private set
    var misses = 0L
        private set
    val size get() = values.size

    fun clear() {
        values.clear()
        chars = 0
    }

    /** Warm only known results, using spare capacity. Never evict a foreground
     * hit or count a speculative read as a demand hit/miss. */
    fun preload(scope: String, revision: String, exact: String?, names: List<String>, manual: String?,
                selection: String?, match: EpgMatch): Boolean {
        val keyChars = scope.length.toLong() + revision.length + (selection?.length ?: 0) +
            (exact?.length ?: 0) + (manual?.length ?: 0) + names.sumOf { it.length.toLong() }
        if (names.size > 8 || keyChars > 16_384L || keyChars > maxChars) return false
        val key = Key(scope, revision, exact, names.toList(), manual, selection)
        val weight = keyChars + (match.id?.length ?: 0) + 32
        // Conservative estimated total cache weight for speculative admission only:
        // two bytes per character-weight unit plus per-entry object/map overhead.
        // This is an estimate, not Android heap instrumentation. Demand limits stay unchanged.
        val estimatedBytes = (chars + weight) * 2 + (values.size.toLong() + 1) * 256
        if (values.containsKey(key) || values.size >= maxEntries || chars + weight > maxChars ||
            estimatedBytes > 2L * 1024 * 1024) return false
        values[key] = Entry(match, weight)
        chars += weight
        return true
    }

    fun resolve(scope: String, revision: String, exact: String?, names: List<String>, manual: String?,
                selection: String? = null, compute: () -> EpgMatch): EpgMatch {
        // A combined catalogue can alternate among different feed selections.
        // Keep their entries in the same bounded LRU, not a single active revision.
        // Revision is always part of the key, so obsolete entries are unreachable.
        val keyChars = scope.length.toLong() + revision.length + (selection?.length ?: 0) +
            (exact?.length ?: 0) + (manual?.length ?: 0) + names.sumOf { it.length.toLong() }
        val cacheable = names.size <= 8 && keyChars <= 16_384L && keyChars <= maxChars
        val key = if (cacheable) Key(scope, revision, exact, names.toList(), manual, selection) else null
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
