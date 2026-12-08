package app.lunatv.player.playback

import app.lunatv.core.*

/** Only actual playback becomes history. VOD checkpoints retain the last valid position. */
internal class HistoryTracker(private val item: LibraryItem, private val emit: (WatchProgress) -> Unit) {
    private var started = false
    private var latest: WatchProgress? = null
    private var lastSave = 0L
    private var finished = false
    fun observe(state: PlaybackState, nowMs: Long) {
        if (finished) return
        val first = !started && state.phase == PlayPhase.PLAYING
        if (first) started = true
        if (!started || state.phase !in listOf(PlayPhase.PLAYING, PlayPhase.PAUSED, PlayPhase.ENDED)) return
        val progress = HistoryPolicy.progress(item.key.kind, state.positionMs, state.durationMs, state.seekable && !state.dynamicWindow,
            state.phase == PlayPhase.ENDED)
        val vod = item.key.kind == MediaKind.MOVIE || item.key.kind == MediaKind.EPISODE
        // Unknown or dynamic timelines must not overwrite a verified checkpoint.
        val known = !vod || progress.durationMs != null
        if (known) latest = progress
        else if (progress.completed) latest = latest?.copy(completed = true) ?: progress
        if (first || (vod && (state.phase == PlayPhase.ENDED || (known && nowMs - lastSave >= 15_000)))) {
            emit(latest ?: progress)
            lastSave = nowMs
        }
        if (state.phase == PlayPhase.ENDED && vod) finished = true
    }
    fun close() {
        if (finished) return
        finished = true
        if (item.key.kind != MediaKind.LIVE) latest?.let(emit)
    }
}
