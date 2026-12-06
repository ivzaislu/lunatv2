package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class GuideInput(val url: String, val shiftMinutes: Int, val ids: Map<GuideChannelKey, String>) {
    override fun toString() = "GuideInput(redacted)"
}

/** First real guide slice. A bounded in-memory cache covers the visible channel batch and
 * the next few hours; no schema change and no claim of offline EPG persistence yet.
 */
internal class XmltvGuideRepository(
    private val reader: CatalogReader,
    private val channels: List<PlaylistListing>
) : GuideRepository {
    private val refs by lazy { channels.associate { GuideChannelKey.live(it) to it.ref } }
    private val loader = XmltvHttpLoader(XmltvHttpLimits(
        xml = XmltvLimits(maxMatched = 4000, maxTextChars = 2048)
    ))
    private val mutex = Mutex()
    private var cache: Snapshot? = null

    private class Snapshot(
        val url: String, val shift: Int, val ids: Set<String>,
        val start: Long, val end: Long, val loaded: Long,
        val programmes: Map<String, List<XmltvProgramme>>
    ) {
        fun covers(input: GuideInput, window: GuideWindow): Boolean =
            url == input.url && shift == input.shiftMinutes && ids == input.ids.values.toSet() &&
                start <= window.startMs && end >= window.endMs &&
                System.nanoTime() - loaded < 15L * 60 * 1_000_000_000
    }

    override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule> =
        withContext(Dispatchers.IO) {
            require(channels.size <= 50 && channels.distinct().size == channels.size)
            val requested = channels.map { refs[it] ?: throw CatalogChanged() }
            mutex.withLock {
                val input = reader.guideInput(requested)
                    ?: return@withLock channels.map { GuideSchedule(it, emptyList()) }
                if (input.ids.isEmpty()) return@withLock channels.map { GuideSchedule(it, emptyList()) }
                val existing = cache?.takeIf { it.covers(input, window) }
                val snapshot = existing ?: run {
                    val start = window.startMs
                    val end = window.endMs + 4L * 60 * 60 * 1000
                    val ids = input.ids.values.toSet()
                    val load = loader.newLoad(input.url)
                    val programmes = suspendCancellableCoroutine<List<XmltvProgramme>> { continuation ->
                        continuation.invokeOnCancellation { load.cancel() }
                        val result = runCatching {
                            val staged = ArrayList<XmltvProgramme>()
                            load.execute(ids, start, end, input.shiftMinutes) { staged.add(it) }
                            staged.toList()
                        }
                        continuation.resumeWith(result)
                    }
                    currentCoroutineContext().ensureActive()
                    val fresh = reader.guideInput(requested) ?: throw CatalogChanged()
                    if (fresh.url != input.url || fresh.shiftMinutes != input.shiftMinutes || fresh.ids != input.ids)
                        throw CatalogChanged()
                    Snapshot(input.url, input.shiftMinutes, ids, start, end, System.nanoTime(),
                        programmes.groupBy { it.channelId }).also { cache = it }
                }
                channels.map { channel ->
                    val id = input.ids[channel]
                    val programmes = snapshot.programmes[id].orEmpty()
                        .filter { it.startMs < window.endMs && it.endMs > window.startMs }
                        .map {
                            GuideProgramme(channel, PlaylistIdentity.digest("xmltv.v1", it.channelId,
                                it.startMs.toString(), it.endMs.toString(), it.title),
                                it.startMs, it.endMs, it.title, it.description)
                        }.distinctBy { it.id }
                    GuideSchedule(channel, programmes)
                }.let { GuidePolicy.validate(channels, it) }
            }
        }
}
