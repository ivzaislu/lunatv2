package app.lunatv.core

/** A session-local deadline. Call with monotonic time; a new connection gets a new instance.
 * Position movement includes live-window rebasing. This does not detect a frozen video decoder
 * when the audio clock continues advancing. */
class StreamWatchdog(private val bufferingMs: Long, private val stalledMs: Long = 15_000L) {
    private var mode = 0
    private var deadline = 0L
    private var position = 0L

    fun reset() { mode = 0 }

    fun expired(nowMs: Long, expected: Boolean, buffering: Boolean, playing: Boolean, positionMs: Long): Boolean {
        val next = if (!expected) 0 else if (buffering) 1 else if (playing) 2 else 0
        if (next == 0) { reset(); return false }
        if (next != mode || (next == 2 && positionMs != position)) {
            mode = next
            deadline = nowMs + if (next == 1) bufferingMs else stalledMs
        }
        position = positionMs
        return nowMs >= deadline
    }
}
