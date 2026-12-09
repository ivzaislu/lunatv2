package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Across all Xtream repositories, at most one catalogue response per media kind.
 * Xtream returns an array, not verified server-side pages. A category snapshot
 * is immutable and local pages are bound to its ordered query result. */
internal class XtreamVodSnapshotCache {
    data class Key(val sourceId: String, val revision: String, val kind: MediaKind, val category: String?)
    private class Snapshot(val key: Key, val rows: List<VodItem>, val at: Long = System.nanoTime()) {
        var query: VodQuery? = null
        var result: List<VodItem> = emptyList()
        var fingerprint: String = ""
    }
    private val locks = mapOf(MediaKind.MOVIE to Mutex(), MediaKind.SERIES to Mutex())
    private val snapshots = mutableMapOf<MediaKind, Snapshot>()
    private val stateLock = Any()
    // Source mutation never waits for a network request. An in-flight load can
    // only publish after validate and a matching invalidation generation.
    private var generation = 0L
    fun invalidate(sourceId: String) = synchronized(stateLock) {
        generation++
        snapshots.entries.removeAll { it.value.key.sourceId == sourceId }
        Unit
    }

    suspend fun page(key: Key, query: VodQuery, cursor: PageCursor?,
                     validate: suspend () -> Unit,
                     load: suspend () -> List<VodItem>): VodPage {
        val lock = requireNotNull(locks[key.kind])
        return lock.withLock {
            validate()
            val (epoch, cached) = synchronized(stateLock) {
                generation to snapshots[key.kind]?.takeIf {
                    it.key == key && (cursor != null || System.nanoTime() - it.at in 0L until 600_000_000_000L)
                }
            }
            val snapshot = cached ?: run {
                // Release the previous full array before receiving a new one.
                synchronized(stateLock) { snapshots.remove(key.kind) }
                val rows = load()
                require(rows.size <= 100_000 && rows.all {
                    it.key.sourceId == key.sourceId && it.key.kind == key.kind &&
                        (key.category == null || it.categoryId == key.category)
                })
                currentCoroutineContext().ensureActive()
                validate()
                Snapshot(key, rows).also { value ->
                    synchronized(stateLock) {
                        if (generation == epoch) snapshots[key.kind] = value
                    }
                }
            }
            if (synchronized(stateLock) { generation != epoch })
                throw ProviderException(ProviderFailure.INCOMPLETE)
            if (snapshot.query != query) {
                val rows = if (query == VodQuery()) snapshot.rows else CatalogQueryPolicy.vod(snapshot.rows, query)
                snapshot.result = rows
                snapshot.fingerprint = PlaylistIdentity.digest("xc.vod.snapshot.v2",
                    key.sourceId, key.revision, key.kind.name, key.category.orEmpty(),
                    query.text, query.order.name, query.year?.toString().orEmpty(),
                    *rows.map { it.key.mediaId }.toTypedArray())
                snapshot.query = query
            }
            val scope = snapshot.fingerprint
            val rows = snapshot.result
            val offset = if (cursor == null) 0 else {
                if (cursor.opaque.substringBefore(':') != scope)
                    throw ProviderException(ProviderFailure.INCOMPLETE)
                cursor.opaque.substringAfter(':').toIntOrNull() ?: error("Invalid cursor")
            }
            require(offset in 0..rows.size)
            val end = minOf(rows.size, offset + 50)
            currentCoroutineContext().ensureActive()
            validate()
            if (synchronized(stateLock) { generation != epoch })
                throw ProviderException(ProviderFailure.INCOMPLETE)
            VodPage(rows.subList(offset, end).toList(),
                if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong())
        }
    }

    fun listed(key: VodKey, revision: String): VodItem? = synchronized(stateLock) {
        snapshots[key.kind]?.takeIf { it.key.sourceId == key.sourceId && it.key.revision == revision }
            ?.rows?.firstOrNull { it.key == key }
    }
}
