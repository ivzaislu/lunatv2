package app.lunatv.core

/**
 * Programme-relative positions are measured in milliseconds from the EPG start.
 * Native seeking is only meaningful for a finite, non-moving media timeline
 * returned by the archive endpoint. A sliding live window is not that timeline.
 */
object ArchiveSeekPolicy {
    fun duration(programme: GuideProgramme): Long = programme.endMs - programme.startMs

    fun seekLimit(programme: GuideProgramme, mediaDurationMs: Long?, seekable: Boolean,
                  dynamicWindow: Boolean): Long? {
        if (!seekable || dynamicWindow || mediaDurationMs == null || mediaDurationMs <= 0) return null
        return minOf(duration(programme), mediaDurationMs)
    }

    /** Limit of a new request: leave at least one full second of programme. */
    fun serverLimit(programme: GuideProgramme): Long = ((duration(programme) - 1000L).coerceAtLeast(0L) / 1000L) * 1000L

    fun serverTarget(programme: GuideProgramme, positionMs: Long): Long =
        (positionMs.coerceIn(0L, serverLimit(programme)) / 1000L) * 1000L

    fun segmentLimit(programme: GuideProgramme, offsetMs: Long, mediaDurationMs: Long?,
                     seekable: Boolean, dynamicWindow: Boolean): Long? {
        if (!seekable || dynamicWindow || mediaDurationMs == null || mediaDurationMs <= 0L) return null
        val remaining = duration(programme) - position(programme, offsetMs)
        return minOf(remaining, mediaDurationMs).takeIf { it > 0L }
    }

    /** Do not scale player milliseconds to fit a different EPG duration. */
    fun position(programme: GuideProgramme, mediaPositionMs: Long): Long =
        mediaPositionMs.coerceIn(0L, duration(programme))

    fun timestamp(programme: GuideProgramme, positionMs: Long): Long =
        programme.startMs + position(programme, positionMs)

    fun move(programme: GuideProgramme, mediaDurationMs: Long?, seekable: Boolean,
             dynamicWindow: Boolean, positionMs: Long, direction: Int, heldMs: Long): Long? {
        val limit = seekLimit(programme, mediaDurationMs, seekable, dynamicWindow) ?: return null
        return SeekPolicy.move(positionMs, limit, direction, heldMs)
    }
}
