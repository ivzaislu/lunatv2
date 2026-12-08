package app.lunatv.core

data class ArchiveNeighbours(val previous: GuideProgramme? = null, val next: GuideProgramme? = null)

/** Pick the nearest non-overlapping programme first, then test its availability.
 * Never skip an unavailable neighbour to play a more distant recording. */
object ArchiveNeighbourPolicy {
    fun nearest(current: GuideProgramme, before: List<GuideProgramme>, after: List<GuideProgramme>): ArchiveNeighbours {
        fun sameChannel(entry: GuideProgramme) = entry.channel == current.channel && entry.id != current.id
        val previous = before.filter { sameChannel(it) && it.endMs <= current.startMs }
            .maxWithOrNull(compareBy<GuideProgramme> { it.endMs }.thenBy { it.startMs }.thenBy { it.id })
        val next = after.filter { sameChannel(it) && it.startMs >= current.endMs }
            .minWithOrNull(compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })
        return ArchiveNeighbours(previous, next)
    }

    fun available(nearest: ArchiveNeighbours, archiveIds: Set<String>, nowMs: Long): ArchiveNeighbours {
        fun eligible(entry: GuideProgramme?) = entry?.takeIf { it.endMs <= nowMs && it.id in archiveIds }
        return ArchiveNeighbours(eligible(nearest.previous), eligible(nearest.next))
    }
}
