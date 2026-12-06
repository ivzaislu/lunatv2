package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test
class ConfirmPressTest {
    @Test fun shortAndLongAreMutuallyExclusive() {
        val p = ConfirmPress()
        p.down(23, 100, false)
        assertEquals(ConfirmAction.OPEN, p.up(23, 200, false))
        p.down(23, 300, false)
        p.down(23, 500, true)
        p.down(23, 850, true)
        assertEquals(ConfirmAction.CONTEXT, p.up(23, 900, false))
        assertNull(p.up(23, 950, false))
    }
    @Test fun canceledOrOrphanEventsNeverLaunch() {
        val p = ConfirmPress()
        p.down(23, 0, true)
        assertNull(p.up(23, 900, false))
        p.down(23, 1000, false)
        assertNull(p.up(23, 1800, true))
        p.down(23, 2000, false)
        p.cancel()
        assertNull(p.up(23, 2100, false))
    }
}
