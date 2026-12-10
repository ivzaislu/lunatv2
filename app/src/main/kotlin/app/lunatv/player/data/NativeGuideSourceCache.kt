package app.lunatv.player.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coalesce capability probes for visible rows of the same published source.
 * Only immutable source kind is cached, never guide configuration, credentials
 * or per-channel availability. Actual schedule reads remain generation-validated. */
internal class NativeGuideSourceCache(
    private val limit: Int = 64,
    private val probe: suspend (sourceId: String, generation: String) -> Boolean
) {
    init { require(limit > 0) }
    private val lock = Mutex()
    private val entries = LinkedHashMap<Pair<String, String>, Boolean>(16, .75f, true)

    suspend fun get(sourceId: String, generation: String): Boolean = lock.withLock {
        val key = sourceId to generation
        entries[key]?.let { return@withLock it }
        val value = probe(sourceId, generation)
        currentCoroutineContext().ensureActive()
        entries[key] = value
        while (entries.size > limit) entries.remove(entries.keys.first())
        value
    }
}
