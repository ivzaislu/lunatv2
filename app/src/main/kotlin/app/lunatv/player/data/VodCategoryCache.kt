package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Screen-triggered stale-while-revalidate. One refresh at a time across all sources.
 * The flow emits saved data before any network work and never replaces it on failure.
 * No global catalogue imports, no periodic network traversal. */
internal class VodCategoryCache(
    private val store: VodCategoryStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val load: suspend (MovieSource, MediaKind) -> VodCategorySummary,
    private val verify: suspend (MovieSource, MediaKind) -> Unit = { _, _ -> }
) {
    data class State(val summaries: Map<String, VodCategorySummary>, val loading: Boolean, val failed: Boolean)
    private val refresh = Mutex()

    private fun fresh(stamp: Long, time: Long, age: Long) = stamp > 0 && time - stamp in 0L until age
    private fun due(entry: VodCategoryStore.Entry?, time: Long, force: Boolean): Boolean =
        force || (!fresh(entry?.attemptAt ?: 0L, time, VodCategoryStore.RETRY) &&
            (entry?.summary == null || !fresh(entry.updatedAt, time, VodCategoryStore.DAY)))

    fun observe(sources: List<MovieSource>, kind: MediaKind, force: Boolean = false): Flow<State> = flow {
        val saved = linkedMapOf<String, VodCategorySummary>()
        val pending = ArrayList<MovieSource>()
        var failed = false
        for (source in sources) {
            // Validate before touching cache; disabled or changed sources cannot publish.
            try { verify(source, kind) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true; continue }
            val entry = runCatching { store.access(source, kind, now()) }.getOrNull()
            entry?.summary?.let { saved[source.id] = it }
            if (due(entry, now(), force)) pending.add(source)
            else if (entry?.summary == null) failed = true
        }
        emit(State(saved.toMap(), saved.isEmpty() && pending.isNotEmpty(), failed))
        // Yield to the foreground category/card navigation when a saved view exists.
        if (saved.isNotEmpty() && pending.isNotEmpty()) delay(250)
        for ((index, source) in pending.withIndex()) {
            val result = refresh.withLock {
                try {
                    verify(source, kind)
                    val current = runCatching { store.read(source, kind) }.getOrNull()
                    if (!due(current, now(), force)) return@withLock current?.summary
                    runCatching { store.attempted(source, kind, now()) }
                    val summary = withTimeoutOrNull(30_000L) { load(source, kind) } ?: return@withLock null
                    verify(source, kind)
                    // Disk failure must not prevent a valid in-memory category list.
                    runCatching { store.write(source, kind, summary, now()) }
                    summary
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { null }
            }
            if (result != null) saved[source.id] = result else failed = true
            emit(State(saved.toMap(), saved.isEmpty() && index < pending.lastIndex, failed))
        }
    }.flowOn(Dispatchers.IO)

    /** VPortal root summary is shared across movie/series; publish both from
     * the same measurement and existing store, not two network traversals.
     * Called by the explicit source check while browse integration is staged. */
    suspend fun refreshVPortal(source: MovieSource, kinds: Set<MediaKind>,
                              loadBoth: suspend () -> VPortalCategorySummaries?): Boolean =
        withContext(Dispatchers.IO) {
            require(source.kind == SourceKind.VPORTAL.name && kinds.isNotEmpty())
            refresh.withLock {
                for (kind in kinds) verify(source, kind)
                for (kind in kinds) {
                    store.access(source, kind, now())
                    store.attempted(source, kind, now())
                }
                val both = loadBoth() ?: return@withLock false
                for (kind in kinds) verify(source, kind)
                store.writeVPortal(source, kinds, both, now())
            }
        }

    /** Read counters for the settings list without network or extending the 30-day lifetime. */
    suspend fun peek(sources: List<MovieSource>): Map<String, Pair<VodCategorySummary?, VodCategorySummary?>> =
        withContext(Dispatchers.IO) {
            sources.associate { source ->
                source.id to (runCatching { store.read(source, MediaKind.MOVIE)?.summary }.getOrNull() to
                    runCatching { store.read(source, MediaKind.SERIES)?.summary }.getOrNull())
            }
        }

    suspend fun prune() = withContext(Dispatchers.IO) { store.pruneIfDue(now()) }
    suspend fun pruneSources(keep: Set<String>) = withContext(Dispatchers.IO) { store.pruneSources(keep) }
}
