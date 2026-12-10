package app.lunatv.player.playback

import androidx.compose.runtime.snapshotFlow
import app.lunatv.core.PlaylistIndex
import app.lunatv.player.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Only policy changes trigger local index work. Keep source generations and
 * the active playback request separate from the replaceable navigation queue. */
internal suspend fun AppGraph.observeLiveVisibility(owner: PlaybackOwner) {
    // No additional policy subscription while browsing without a live queue.
    snapshotFlow { owner.launch?.liveTarget != null || owner.previousLive != null }
        .collectLatest { hasLive ->
            if (!hasLive) return@collectLatest
            observeActiveVisibility(owner)
        }
}

private suspend fun AppGraph.observeActiveVisibility(owner: PlaybackOwner) {
    snapshotFlow { owner.launch }.combine(settings.playlistGroups) { launch, policies -> launch to policies }
        .collectLatest { (launch, policies) ->
            owner.invalidatePreviousVisibility(policies)
            val current = launch?.liveTarget ?: return@collectLatest
            val previous = current.queue.visibility ?: return@collectLatest
            val next = previous.updated(policies)
            if (next == previous) return@collectLatest
            val target = try {
                val available = catalogReader.sources.first()
                val parts = next.sources.map { saved ->
                    val source = available.firstOrNull {
                        it.sourceId == saved.sourceId && it.generation == saved.generation
                    } ?: throw IllegalStateException("Catalogue changed")
                    val base = catalogReader.index(source)
                    withContext(Dispatchers.Default) { base.withGroups(next.policies.getValue(source.sourceId)) }
                }
                withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val index = if (parts.size == 1) parts.single()
                        else PlaylistIndex.combine(parts) { context.ensureActive() }
                    current.queue.reproject(index, next, current.ref)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            owner.applyVisibility(launch, target)
        }
}
