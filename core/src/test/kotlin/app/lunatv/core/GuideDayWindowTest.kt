package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class GuideDayWindowTest {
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
