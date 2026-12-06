package app.lunatv.core

/** Total retry budget per playback request. A transient success does not reset the budget. */
object SessionPolicy {
    fun retryDelay(attempt: Int, temporaryFailure: Boolean, liveEnded: Boolean): Long? =
        if (temporaryFailure || liveEnded) PlaybackRecovery.delayMs(attempt) else null

    /** Ordinary live playback always reconnects at the live edge. */
    fun resumePosition(kind: PlaybackKind, lastPositionMs: Long?, initialPositionMs: Long): Long =
        if (kind == PlaybackKind.LIVE) 0 else (lastPositionMs ?: initialPositionMs).coerceAtLeast(0)
}
