package app.lunatv.core

/** Time is UTC epoch milliseconds, never local wall-clock time. */
data class GuideWindow(val startMs: Long, val endMs: Long) {
    init { require(startMs >= 0 && endMs > startMs && endMs - startMs <= 26 * 60 * 60 * 1000L) }
    val durationMs get() = endMs - startMs
}
data class GuideChannelKey(val sourceId: String, val mediaId: String) {
    init { require(sourceId.isNotBlank() && mediaId.isNotBlank()) }
    override fun toString() = "GuideChannelKey(redacted)"
    companion object {
        fun live(row: PlaylistListing) = GuideChannelKey(row.ref.sourceId, row.ref.stableId)
    }
}
data class GuideProgramme(val channel: GuideChannelKey, val id: String, val startMs: Long,
    val endMs: Long, val title: String, val description: String? = null, val catchupId: String? = null) {
    init { require(id.isNotBlank() && startMs >= 0 && endMs > startMs) }
    override fun toString() = "GuideProgramme(redacted)"
}
data class GuideCell(val startMs: Long, val endMs: Long, val programme: GuideProgramme?) {
    val durationMs get() = endMs - startMs
}
data class GuideSchedule(val channel: GuideChannelKey, val programmes: List<GuideProgramme>) {
    init { require(programmes.all { it.channel == channel }) }
    override fun toString() = "GuideSchedule(redacted)"
}

/** Missing schedule is not an error. Transport or parse failures must throw.
 * Implementations must scope all returned data to requested channels and window.
 * A programme's timestamps do not prove archive availability.
 */
interface GuideRepository {
    suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow): List<GuideSchedule>
    suspend fun canReplay(programme: GuideProgramme, nowMs: Long): Boolean = false
}

object GuidePolicy {
    fun validate(channels: List<GuideChannelKey>, rows: List<GuideSchedule>): List<GuideSchedule> {
        require(channels.size <= 50 && channels.distinct().size == channels.size)
        require(rows.size <= channels.size && rows.map { it.channel }.distinct().size == rows.size)
        require(rows.all { it.channel in channels && it.programmes.size <= 512 })
        return rows
    }

    /** Deterministically clip programmes to the window and fill missing time with explicit gaps.
     * Earlier-starting programmes win overlapping time; identical IDs never create duplicate cells.
     */
    fun cells(window: GuideWindow, schedule: GuideSchedule?): List<GuideCell> {
        val result = mutableListOf<GuideCell>()
        var cursor = window.startMs
        val programmes = schedule?.programmes.orEmpty().sortedWith(
            compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id }).distinctBy { it.id }
        for (programme in programmes) {
            val end = minOf(programme.endMs, window.endMs)
            val start = maxOf(programme.startMs, cursor)
            if (end <= start) continue
            if (start > cursor) result.add(GuideCell(cursor, start, null))
            result.add(GuideCell(start, end, programme))
            cursor = end
            if (cursor >= window.endMs) break
        }
        if (cursor < window.endMs) result.add(GuideCell(cursor, window.endMs, null))
        return result
    }
    fun current(schedule: GuideSchedule?, nowMs: Long): GuideProgramme? =
        schedule?.programmes?.filter { nowMs >= it.startMs && nowMs < it.endMs }
            ?.minWithOrNull(compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })

    fun next(schedule: GuideSchedule?, nowMs: Long): GuideProgramme? {
        val from = current(schedule, nowMs)?.endMs ?: nowMs
        return schedule?.programmes?.filter { it.startMs >= from }
            ?.minWithOrNull(compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })
    }
}
