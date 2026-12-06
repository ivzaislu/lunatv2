package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class StreamWatchdogTest {
    @Test fun stalledClockAndBufferingHaveSeparateDeadlines() {
        val w = StreamWatchdog(50_000)
        assertFalse(w.expired(0, true, false, true, 0))
        assertFalse(w.expired(14_999, true, false, true, 0))
        assertTrue(w.expired(15_000, true, false, true, 0))
        w.reset()
        assertFalse(w.expired(20_000, true, true, false, 0))
        // Buffered position movement must not conceal endless buffering.
        assertFalse(w.expired(69_999, true, true, false, 500))
        assertTrue(w.expired(70_000, true, true, false, 1000))
    }
    @Test fun progressPauseAndSeekResetTheDeadline() {
        val w = StreamWatchdog(50_000)
        assertFalse(w.expired(0, true, false, true, 0))
        assertFalse(w.expired(14_000, true, false, true, 100))
        assertFalse(w.expired(28_000, true, false, true, 200))
        assertFalse(w.expired(100_000, false, true, false, 200))
        assertFalse(w.expired(200_000, true, false, true, 200))
        w.reset() // explicit seek, including seek to the same position
        assertFalse(w.expired(220_000, true, false, true, 200))
        assertTrue(w.expired(235_000, true, false, true, 200))
    }
}
