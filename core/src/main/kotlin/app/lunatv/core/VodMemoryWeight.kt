package app.lunatv.core

/** A conservative text/record budget in estimated character units, not JVM heap bytes.
 * Strings, keys, lists and per-record overhead count; no artwork bitmaps or URLs of
 * playable streams are retained here. */
object VodMemoryWeight {
    private fun chars(value: String?) = value?.length?.toLong() ?: 0L
    fun metadata(value: VodMetadata): Long = 128L +
        chars(value.title) + chars(value.originalTitle) + chars(value.overview) +
        chars(value.poster) + chars(value.backdrop) + chars(value.trailerYoutubeId) +
        chars(value.externalIds?.imdbId) +
        value.genres.sumOf { 16L + it.length } + value.cast.sumOf { 16L + it.length } +
        value.directors.sumOf { 16L + it.length }
    fun item(value: VodItem): Long = 128L + chars(value.key.sourceId) + chars(value.key.mediaId) +
        chars(value.providerTitle) + chars(value.categoryId) + chars(value.parentSeriesId) +
        chars(value.providerRoute) + chars(value.parentSeriesTitle) +
        chars(value.catalogAlias?.sourceId) + chars(value.catalogAlias?.mediaId) + metadata(value.providerMetadata) + (value.enrichment?.let(::metadata) ?: 0L)
}

/** Caller owns synchronization. Access-order TTL cache with a weight AND item limit.
 * Large values can still be returned to the caller but are not retained in the LRU. */
internal class WeightedVodCache<K, V>(
    private val maxEntries: Int,
    private val maxWeight: Long,
    private val ttlNanos: Long,
    private val weigh: (V) -> Long,
    private val now: () -> Long = System::nanoTime
) {
    private class Entry<V>(val value: V, val weight: Long, val at: Long)
    private val values = LinkedHashMap<K, Entry<V>>(16, .75f, true)
    private var weight = 0L
    init { require(maxEntries > 0 && maxWeight > 0 && ttlNanos > 0) }

    private fun remove(key: K) { values.remove(key)?.let { weight -= it.weight } }
    private fun prune(time: Long) {
        values.entries.filter { time - it.value.at !in 0L until ttlNanos }
            .map { it.key }.forEach(::remove)
    }
    fun get(key: K): V? {
        val entry = values[key] ?: return null
        if (now() - entry.at !in 0L until ttlNanos) {
            remove(key)
            return null
        }
        return entry.value
    }
    fun put(key: K, value: V) {
        val time = now()
        prune(time)
        remove(key)
        val size = weigh(value)
        require(size >= 0)
        if (size > maxWeight) return
        values[key] = Entry(value, size, time)
        weight += size
        while (values.size > maxEntries || weight > maxWeight) remove(values.keys.first())
    }
    fun clear() { values.clear(); weight = 0L }
}
