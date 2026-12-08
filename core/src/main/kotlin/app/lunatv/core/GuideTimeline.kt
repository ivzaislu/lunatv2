package app.lunatv.core

/** Each channel owns its viewport. Moving one row cannot change another row's time.
 * The ruler uses the selected row's window; UTC arithmetic crosses midnight/DST.
 */
data class GuideTimeline(val initialStartMs: Long, private val starts: Map<String, Long> = emptyMap()) {
    init { require(initialStartMs >= 0) }
    companion object {
        const val HALF_HOUR = 30 * 60 * 1000L
        const val WINDOW_MS = 4 * HALF_HOUR
        const val RANGE_MS = 7 * 24 * 60 * 60 * 1000L

        fun focusIndex(cells: List<GuideCell>, anchorMs: Long): Int =
            cells.indexOfFirst { anchorMs >= it.startMs && anchorMs < it.endMs }
                .let { if (it >= 0) it else if (cells.isNotEmpty() && anchorMs >= cells.last().endMs) cells.lastIndex else 0 }
    }

    fun window(channel: String): GuideWindow {
        val start = starts[channel] ?: initialStartMs
        return GuideWindow(start, start + WINDOW_MS)
    }

    fun at(channel: String, startMs: Long): GuideTimeline {
        val bounded = startMs.coerceIn((initialStartMs - RANGE_MS).coerceAtLeast(0), initialStartMs + RANGE_MS)
        if (window(channel).startMs == bounded) return this
        return copy(starts = if (bounded == initialStartMs) starts - channel else starts + (channel to bounded))
    }

    fun page(channel: String, direction: Int): GuideTimeline {
        require(direction == -1 || direction == 1)
        return at(channel, window(channel).startMs + direction * WINDOW_MS)
    }

    fun reset(channel: String): GuideTimeline = at(channel, initialStartMs)
}
