package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class CounterRateTest {
    @Test fun reportsMeasuredDeltaUsingElapsedTimeNotPollingInterval() {
        val rate = CounterRate()
        assertNull(rate.sample(100, 1000))
        assertNull(rate.sample(400, 1015))
        assertEquals(50.0, rate.sample(1300, 1060)!!, 0.0001)
        assertEquals(50.0, rate.sample(1600, 1070)!!, 0.0001)
        assertEquals(25.0, rate.sample(2500, 1090)!!, 0.0001)
    }
    @Test fun resetsForPauseDecoderReplacementAndLongGap() {
        val rate = CounterRate()
        rate.sample(0, 100)
        assertEquals(0.0, rate.sample(1000, 100)!!, 0.0001)
        assertNull(rate.sample(1200, null))
        assertNull(rate.sample(1300, 200))
        assertNull(rate.sample(2500, 10))
        assertEquals(50.0, rate.sample(3500, 60)!!, 0.0001)
        assertNull(rate.sample(10000, 300))
        assertNull(rate.sample(1, 0))
        rate.reset()
        assertNull(rate.sample(2000, 400))
    }
}
