package app.lunatv.player.playback

import app.lunatv.core.*

/** Only actual playback starts a history entry; segment offsets alone are not progress. */
internal class ArchiveHistoryTracker(private val item: ArchiveHistoryItem,
                                    private val emit: (WatchProgress) -> Unit) {
    private var started = false
    private var finished = false
    private var latest: WatchProgress? = null
    private var lastSave = 0L

    fun observe(state: SessionState, nowMs: Long) {
        if (finished || state.playback.kind != PlaybackKind.ARCHIVE ||
            state.stage !in listOf(ConnectionStage.ACTIVE, ConnectionStage.FINISHED)) return
        val playback = state.playback
        val first = !started && playback.phase == PlayPhase.PLAYING
        if (first) started = true
        if (!started || playback.phase !in listOf(PlayPhase.PLAYING, PlayPhase.PAUSED, PlayPhase.ENDED)) return
        val progress = ArchiveHistoryPolicy.progress(item.key, state.archiveOffsetMs, playback.positionMs,
            playback.durationMs, playback.dynamicWindow)
        if (progress != null) latest = progress
        if (first || (latest != null && playback.phase == PlayPhase.ENDED) ||
            (progress != null && nowMs - lastSave >= 15_000L)) {
            emit(latest ?: WatchProgress())
            lastSave = nowMs
        }
        if (playback.phase == PlayPhase.ENDED) finished = true
    }

    fun close() {
        if (finished) return
        finished = true
        latest?.let(emit)
    }
}
