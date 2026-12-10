package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One active catalogue per kind, plus a small shared budget for recently
 * visited categories of the same source. No persistent catalogue or stream URLs. */
internal class XtreamVodSnapshotCache(
    private val now: () -> Long = System::nanoTime,
    private val inactiveRows: Int = 1200,
    private val inactiveWeight: Long = 1_000_000L
) {
    init { require(inactiveRows >= 0 && inactiveWeight >= 0) }
    data class Key(val sourceId: String, val revision: String, val kind: MediaKind, val category: String?)
    private class Snapshot(val key: Key, val rows: List<VodItem>, val at: Long) {
        var query: VodQuery? = null
        var result: List<VodItem> = emptyList()
        // The source snapshot is immutable: a query's ordered IDs cannot change.
        private val fingerprints = LinkedHashMap<VodQuery, String>(4, .75f, true)
        fun fingerprint(query: VodQuery): String = fingerprints[query] ?: PlaylistIdentity.digestParts(
            sequenceOf("xc.vod.snapshot.v2", key.sourceId, key.revision, key.kind.name, key.category.orEmpty(),
                query.text, query.order.name, query.year?.toString().orEmpty()) +
                result.asSequence().map { it.key.mediaId }
        ).also {
            fingerprints[query] = it
            while (fingerprints.size > 4) fingerprints.remove(fingerprints.keys.first())
        }
        fun releaseQuery() { query = null; result = emptyList() }
        val weight by lazy { rows.sumOf(VodMemoryWeight::item) }
    }
    private val locks = mapOf(MediaKind.MOVIE to Mutex(), MediaKind.SERIES to Mutex())
    private val snapshots = mutableMapOf<MediaKind, Snapshot>()
    private val inactive = LinkedHashMap<Key, Snapshot>(4, .75f, true)
    private val stateLock = Any()
    private var generation = 0L
    private fun fresh(s: Snapshot) = now() - s.at in 0L until 600_000_000_000L
    private fun trimInactive() {
        inactive.entries.removeAll { !fresh(it.value) }
        while (inactive.size > 2 || inactive.values.sumOf { it.rows.size.toLong() } > inactiveRows ||
            inactive.values.sumOf { it.weight } > inactiveWeight) inactive.remove(inactive.keys.first())
    }
    fun invalidate(sourceId: String) = synchronized(stateLock) {
        generation++
        snapshots.entries.removeAll { it.value.key.sourceId == sourceId }
        inactive.keys.removeAll { it.sourceId == sourceId }
        Unit
    }
    /** Keep active browsing/cursor state on player entry; discard optional backtracking cache. */
    fun trimInactiveMemory() = synchronized(stateLock) { inactive.clear() }

    suspend fun page(key: Key, query: VodQuery, cursor: PageCursor?,
                     validate: suspend () -> Unit,
                     load: suspend () -> List<VodItem>): VodPage {
        val lock = requireNotNull(locks[key.kind])
        return lock.withLock {
            validate()
            val (epoch, cached) = synchronized(stateLock) {
                val previous = snapshots[key.kind]
                if (previous?.key == key && (cursor != null || fresh(previous))) generation to previous
                else {
                    val restored = inactive.remove(key)?.takeIf(::fresh)
                    snapshots.remove(key.kind)
                    // Retain only a small recent category of the same source/revision.
                    // Never retain a large inactive catalogue alongside a new one.
                    if (previous != null && previous.key.sourceId == key.sourceId &&
                        previous.key.revision == key.revision && previous.key != key &&
                        fresh(previous) && previous.rows.size <= inactiveRows && previous.weight <= inactiveWeight) {
                        previous.releaseQuery()
                        inactive[previous.key] = previous
                    }
                    inactive.keys.removeAll { it.kind == key.kind &&
                        (it.sourceId != key.sourceId || it.revision != key.revision) }
                    trimInactive()
                    generation to restored
                }
            }
            val snapshot = cached ?: run {
                val rows = load()
                require(rows.size <= 100_000 && rows.all {
                    it.key.sourceId == key.sourceId && it.key.kind == key.kind &&
                        (key.category == null || it.categoryId == key.category)
                })
                currentCoroutineContext().ensureActive()
                Snapshot(key, rows, now())
            }
            if (synchronized(stateLock) { generation != epoch })
                throw ProviderException(ProviderFailure.INCOMPLETE)
            if (snapshot.query != query) {
                snapshot.result = if (query == VodQuery()) snapshot.rows else CatalogQueryPolicy.vod(snapshot.rows, query)
                snapshot.query = query
            }
            val rows = snapshot.result
            // A terminal first page needs no ordered-ID hash at all. Retain the
            // existing deterministic cursor format across snapshot eviction.
            val scope = if (cursor != null || rows.size > 50) snapshot.fingerprint(query) else ""
            val offset = if (cursor == null) 0 else {
                if (cursor.opaque.substringBefore(':') != scope)
                    throw ProviderException(ProviderFailure.INCOMPLETE)
                cursor.opaque.substringAfter(':').toIntOrNull() ?: error("Invalid cursor")
            }
            require(offset in 0..rows.size)
            val end = minOf(rows.size, offset + 50)
            currentCoroutineContext().ensureActive()
            validate()
            synchronized(stateLock) {
                if (generation != epoch) throw ProviderException(ProviderFailure.INCOMPLETE)
                snapshots[key.kind] = snapshot
            }
            VodPage(rows.subList(offset, end).toList(),
                if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong())
        }
    }

    fun listed(key: VodKey, revision: String): VodItem? = synchronized(stateLock) {
        val active = snapshots[key.kind]?.takeIf { it.key.sourceId == key.sourceId && it.key.revision == revision }
            ?.rows?.firstOrNull { it.key == key }
        active ?: inactive.values.firstNotNullOfOrNull { snapshot ->
            if (snapshot.key.kind == key.kind && snapshot.key.sourceId == key.sourceId &&
                snapshot.key.revision == revision && fresh(snapshot))
                snapshot.rows.firstOrNull { it.key == key } else null
        }
    }
}
