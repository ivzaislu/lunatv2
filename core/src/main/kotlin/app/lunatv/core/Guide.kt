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
     *
     * Hot path (guide grid rows): the full sort + distinctBy materialized every
     * schedule before the first cell could render. The clip loop only consumes
     * programmes in (startMs, endMs) order, so candidates are selected with a
     * single bounded scan and only the ~window-sized winner set is sorted.
     * Output is identical: the sort is total (startMs, endMs, id), so the
     * earliest-starting programme per ID is the same winner distinctBy keeps,
     * and programmes starting at/after the window end are skipped by the loop
     * either way. Programmes ending at/before the cursor are NOT skipped in
     * the scan — they may still be the distinctBy winner for their ID, and
     * dropping them could let a later duplicate leak into the output.
     */
    fun cells(window: GuideWindow, schedule: GuideSchedule?): List<GuideCell> {
        val result = mutableListOf<GuideCell>()
        var cursor = window.startMs
        val programmes = schedule?.programmes.orEmpty()
        if (programmes.isEmpty()) {
            if (cursor < window.endMs) result.add(GuideCell(cursor, window.endMs, null))
            return result
        }
        // One scan: keep the earliest-starting programme per ID that overlaps
        // the window. Ties on startMs resolve to the smaller endMs, then id —
        // exactly the old comparator's order. Only the startMs >= window.endMs
        // skip is safe here: a programme ending at or before the cursor may
        // still be the distinctBy winner for its ID, and a later duplicate of
        // that ID could otherwise be emitted as a cell (the clip loop skips it
        // either way, but the legacy output never contained it).
        val winners = HashMap<String, GuideProgramme>(programmes.size)
        for (programme in programmes) {
            if (programme.startMs >= window.endMs) continue
            val previous = winners[programme.id]
            if (previous == null || compareProgrammes(programme, previous) < 0) winners[programme.id] = programme
        }
        val ordered = winners.values.sortedWith(::compareProgrammes)
        for (programme in ordered) {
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
    private fun compareProgrammes(a: GuideProgramme, b: GuideProgramme) =
        compareValuesBy(a, b, { it.startMs }, { it.endMs }, { it.id })
    fun current(schedule: GuideSchedule?, nowMs: Long): GuideProgramme? =
        schedule?.programmes?.filter { nowMs >= it.startMs && nowMs < it.endMs }
            ?.minWithOrNull(compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })

    fun next(schedule: GuideSchedule?, nowMs: Long): GuideProgramme? {
        val from = current(schedule, nowMs)?.endMs ?: nowMs
        return schedule?.programmes?.filter { it.startMs >= from }
            ?.minWithOrNull(compareBy<GuideProgramme> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })
    }
}
