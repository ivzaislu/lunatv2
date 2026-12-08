package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class GuideDayWindowTest {
    @Test fun archiveOpeningUsesCalendarDayAndClampsOutsideRange() {
        val zone = TimeZone.getTimeZone("Europe/Berlin")
        val now = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, 30, 12, 0) }.timeInMillis
        val previous = GuideDayWindow.at(now, -1, zone)
        assertEquals(-1, GuideDayWindow.offsetFor(now, previous.startMs, zone))
        assertEquals(-1, GuideDayWindow.offsetFor(now, previous.endMs - 1, zone))
        assertEquals(0, GuideDayWindow.offsetFor(now, previous.endMs, zone))
        assertEquals(-7, GuideDayWindow.offsetFor(now, 0L, zone))
        assertEquals(7, GuideDayWindow.offsetFor(now, now + 30 * 86_400_000L, zone))
    }

    @Test fun contiguousCalendarDaysAcrossDst() {
        val zone = TimeZone.getTimeZone("Europe/Berlin")
        fun noon(month: Int, day: Int) = Calendar.getInstance(zone).apply {
            clear()
            set(2026, month, day, 12, 0, 0)
        }.timeInMillis
        val spring = noon(Calendar.MARCH, 29)
        val autumn = noon(Calendar.OCTOBER, 25)
        assertEquals(23 * 3600000L, GuideDayWindow.at(spring, 0, zone).durationMs)
        assertEquals(25 * 3600000L, GuideDayWindow.at(autumn, 0, zone).durationMs)
        for (now in listOf(spring, autumn)) {
            assertEquals(GuideDayWindow.at(now, -1, zone).endMs, GuideDayWindow.at(now, 0, zone).startMs)
            assertEquals(GuideDayWindow.at(now, 0, zone).endMs, GuideDayWindow.at(now, 1, zone).startMs)
        }
    }
}
