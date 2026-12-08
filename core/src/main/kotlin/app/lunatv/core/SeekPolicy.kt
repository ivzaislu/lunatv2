package app.lunatv.core

/** Remote scrub steps. Preview is local; the engine is asked to seek only on commit. */
object SeekPolicy {
    /** A live HLS/DASH window may report a duration but is not a programme timeline.
     * Future catch-up must use its own programme-relative seeking policy. */
    fun showMediaSeek(kind: PlaybackKind): Boolean = kind == PlaybackKind.VOD || kind == PlaybackKind.RECORDING

    fun stepMs(heldMs: Long): Long = when {
        heldMs < 1500 -> 10000L
        heldMs < 4000 -> 30000L
        heldMs < 9000 -> 60000L
        else -> 180000L
    }

    fun move(positionMs: Long, durationMs: Long, direction: Int, heldMs: Long): Long {
        require(direction == -1 || direction == 1)
        if (durationMs <= 0) return 0
        val at = positionMs.coerceIn(0, durationMs)
        val step = stepMs(heldMs)
        return if (direction > 0) at + minOf(step, durationMs - at) else (at - step).coerceAtLeast(0)
    }
}
