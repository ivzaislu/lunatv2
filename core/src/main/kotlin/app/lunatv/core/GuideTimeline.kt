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

        /** Same local half-hour anchor for grid, list and now/next. */
        fun halfHourStart(now: Long): Long = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.MINUTE, get(java.util.Calendar.MINUTE) / 30 * 30)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        fun focusIndex(cells: List<GuideCell>, anchorMs: Long): Int =
            cells.indexOfFirst { anchorMs >= it.startMs && anchorMs < it.endMs }
                .let { if (it >= 0) it else if (cells.isNotEmpty() && anchorMs >= cells.last().endMs) cells.lastIndex else 0 }
    }

    /** Open the selected row at an archive time without moving other rows or extending the browsing range. */
    fun openAt(channel: String, anchorMs: Long, halfHourStartMs: Long): Pair<GuideTimeline, Long> {
        val next = at(channel, halfHourStartMs)
        val window = next.window(channel)
        return next to anchorMs.coerceIn(window.startMs, window.endMs - 1L)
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

    /** The channel browser starts at live time, never at an archive page.
     * Keep a future viewport, but rebase expired viewports to the live half-hour. */
    fun liveWindow(channel: String, liveStartMs: Long): GuideWindow {
        val start = maxOf(window(channel).startMs, liveStartMs)
        return GuideWindow(start, start + WINDOW_MS)
    }

    /** The first visible cell is the current programme (or a real gap).
     * Read the untrimmed window from cache; clip only the presentation. */
    fun visibleWindow(window: GuideWindow, nowMs: Long): GuideWindow =
        if (nowMs > window.startMs && nowMs < window.endMs) GuideWindow(nowMs, window.endMs) else window

    fun livePage(channel: String, direction: Int, liveStartMs: Long): GuideTimeline {
        require(direction == -1 || direction == 1)
        return at(channel, (liveWindow(channel, liveStartMs).startMs + direction * WINDOW_MS)
            .coerceAtLeast(liveStartMs))
    }
}
