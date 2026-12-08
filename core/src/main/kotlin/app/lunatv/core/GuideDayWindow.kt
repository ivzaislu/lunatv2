package app.lunatv.core

import java.util.Calendar
import java.util.TimeZone

/** Calendar-day archive browsing, respecting 23/25-hour DST days. */
object GuideDayWindow {
    /** Clamp to the existing calendar-day browsing range, including DST boundaries. */
    fun offsetFor(nowMs: Long, anchorMs: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        for (offset in -7..7) {
            val window = at(nowMs, offset, zone)
            if (anchorMs < window.endMs) return offset
        }
        return 7
    }

    fun at(nowMs: Long, offset: Int, zone: TimeZone = TimeZone.getDefault()): GuideWindow {
        require(offset in -7..7)
        val calendar = Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, offset)
        }
        val start = calendar.timeInMillis
        calendar.add(Calendar.DAY_OF_YEAR, 1)
        return GuideWindow(start, calendar.timeInMillis)
    }
}
