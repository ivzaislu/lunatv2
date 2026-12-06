package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class DisplayCadenceTest {
    private val current = DisplayMode(1, 1920, 1080, 60f)
    @Test fun preservesResolutionAndFractionalCadence() {
        val modes = listOf(current, DisplayMode(2, 1920, 1080, 50f),
            DisplayMode(3, 3840, 2160, 50f), DisplayMode(4, 1920, 1080, 24f),
            DisplayMode(5, 1920, 1080, 23.976f))
        assertEquals(2, DisplayCadence.choose(25f, current, modes)?.id)
        assertEquals(5, DisplayCadence.choose(23.976f, current, modes)?.id)
        assertEquals(4, DisplayCadence.choose(24f, current, modes)?.id)
        assertEquals(1, DisplayCadence.choose(30f, current, modes)?.id)
        assertNull(DisplayCadence.choose(25f, current, listOf(current, modes[2])))
        assertNull(DisplayCadence.choose(Float.NaN, current, modes))
        assertNull(DisplayCadence.choose(23.976f, current, listOf(current, modes[3])))
    }
    @Test fun restoresOriginalPreferenceAndRespectsExternalOwners() {
        val lease = DisplayPreferenceLease()
        assertNull(lease.release(0) { true }) // disabled/no switch
        lease.request(0, 2)
        lease.request(2, 3) // multiple switches retain the original system preference
        assertEquals(0, lease.release(3) { true })
        assertNull(lease.release(3) { true })
        lease.request(7, 2)
        assertEquals(7, lease.release(2) { it == 7 })
        lease.request(7, 2)
        assertEquals(0, lease.release(2) { false }) // disconnected display
        lease.request(7, 2)
        assertNull(lease.release(9) { true }) // another owner changed the preference
    }

    @Test fun requiresContinuousStableMetadataAndResetsOnUnknownFps() {
        val stable = StableCadence()
        assertNull(stable.sample(0, 25f))
        assertNull(stable.sample(4999, 25f))
        assertEquals(25f, stable.sample(5000, 25f))
        assertNull(stable.sample(6000, 24f))
        assertNull(stable.sample(10000, null))
        assertNull(stable.sample(20000, 24f))
        assertNull(stable.sample(24999, 24f))
        assertEquals(24f, stable.sample(25000, 24f))
        stable.reset()
        assertNull(stable.sample(30000, 24f))
    }
}
