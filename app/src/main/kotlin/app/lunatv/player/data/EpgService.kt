package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withContext

internal class EpgNowNext(val current: GuideProgramme?, val next: GuideProgramme?) {
    override fun toString() = "EpgNowNext(redacted)"
}

/** Read-only now/next queries never trigger networking or wait for the import mutex.
 * Auto refresh runs only while the host activity is STARTED, once per source per pass.
 */
internal class EpgService(private val reader: CatalogReader, private val cache: EpgCacheStore) {
    suspend fun nowNext(ref: PlaylistRef, now: Long = System.currentTimeMillis()): EpgNowNext? =
        withContext(Dispatchers.IO) {
            val input = try { reader.guideInput(listOf(ref)) }
            catch (_: CatalogChanged) { null } ?: return@withContext null
            val key = GuideChannelKey(ref.sourceId, ref.stableId)
            val id = input.ids[key] ?: return@withContext null
            val fingerprint = input.fingerprint(ref)
            // Bound lookahead, and permit a near-end snapshot to return its current show.
            val snapshot = cache.snapshot(ref.sourceId)?.takeIf {
                it.fingerprint == fingerprint && now >= it.startMs && now < it.endMs
            } ?: return@withContext null
            val end = minOf(now + 24 * 3600000L, snapshot.endMs)
            val rows = cache.readPublished(ref.sourceId, fingerprint, id, now, end)
            val schedule = GuideSchedule(key, rows.map {
                GuideProgramme(key, it.programmeId, it.startMs, it.endMs, it.title, it.description)
            })
            currentCoroutineContext().ensureActive()
            val fresh = try { reader.guideInput(listOf(ref)) }
            catch (_: CatalogChanged) { null } ?: return@withContext null
            if (fresh.fingerprint(ref) != fingerprint || fresh.ids != input.ids) return@withContext null
            val current = GuidePolicy.current(schedule, now)
            val next = GuidePolicy.next(schedule, now)
            if (current == null && next == null) null else EpgNowNext(current, next)
        }

    suspend fun refreshWhileStarted() = withContext(Dispatchers.IO) {
        val repository = XmltvGuideRepository(reader, emptyList(), cache)
        reader.sources.retryWhen { cause, _ ->
            if (cause is CancellationException) false else { delay(60_000); true }
        }.collectLatest { sources ->
            // Avoid competing with startup/playback initialization. New catalog generations
            // cancel stale work, including active HTTP calls.
            delay(3000)
            while (true) {
                for (source in sources) {
                    currentCoroutineContext().ensureActive()
                    try { repository.refreshSource(source) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* EPG must never interrupt playback; retry is bounded. */ }
                }
                delay(15 * 60 * 1000L)
            }
        }
    }
}
