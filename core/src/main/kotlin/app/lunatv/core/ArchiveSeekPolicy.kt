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

    /** Limit of a new request: leave at least one full unit of programme. */
    fun serverLimit(programme: GuideProgramme, stepMs: Long = 1000L): Long {
        require(stepMs == 1000L || stepMs == 60_000L)
        return ((duration(programme) - stepMs).coerceAtLeast(0L) / stepMs) * stepMs
    }

    fun serverTarget(programme: GuideProgramme, positionMs: Long, stepMs: Long = 1000L): Long =
        (positionMs.coerceIn(0L, serverLimit(programme, stepMs)) / stepMs) * stepMs

    /** Keep native fine seeking where possible; otherwise advance to a reachable minute. */
    fun moveTarget(programme: GuideProgramme, positionMs: Long, direction: Int, heldMs: Long,
                   nativeStartMs: Long, nativeEndMs: Long?, serverStepMs: Long): Long {
        val serverEnd = serverLimit(programme, serverStepMs)
        val candidate = SeekPolicy.move(positionMs, maxOf(serverEnd, nativeEndMs ?: 0L), direction, heldMs)
        if (nativeEndMs != null && candidate in nativeStartMs..nativeEndMs) return candidate
        if (serverStepMs == 1000L) return serverTarget(programme, candidate, serverStepMs)
        val unit = maxOf(SeekPolicy.stepMs(heldMs), serverStepMs)
        val base = serverTarget(programme, positionMs, serverStepMs)
        val target = if (direction > 0) base + minOf(unit, serverEnd - base) else (base - unit).coerceAtLeast(0L)
        return serverTarget(programme, target, serverStepMs)
    }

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
