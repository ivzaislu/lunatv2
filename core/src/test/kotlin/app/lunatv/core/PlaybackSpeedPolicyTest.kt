package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class PlaybackSpeedPolicyTest {
    @Test fun validatesSavedRatesAndRestrictsKindsAndCapabilities() {
        for (rate in PlaybackSpeedPolicy.rates) assertEquals(rate, PlaybackSpeedPolicy.normalize(rate), 0f)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f, 3f, 1.1f)) {
            assertEquals(1f, PlaybackPreferences(vodSpeed = bad).normalized().vodSpeed, 0f)
        }
        for (kind in PlaybackKind.entries) {
            assertEquals(kind == PlaybackKind.VOD || kind == PlaybackKind.RECORDING,
                PlaybackSpeedPolicy.supported(kind, true, 60000L, true))
            assertFalse(PlaybackSpeedPolicy.supported(kind, false, 60000L, true))
            assertFalse(PlaybackSpeedPolicy.supported(kind, true, null, true))
            assertFalse(PlaybackSpeedPolicy.supported(kind, true, 60000L, false))
        }
        assertEquals(1f, PlaybackSpeedPolicy.effective(2f, false), 0f)
    }
    @Test fun afrOnlyRunsAtNormalSpeed() {
        assertTrue(PlaybackSpeedPolicy.allowAfr(true, 1f))
        assertFalse(PlaybackSpeedPolicy.allowAfr(false, 1f))
        for (rate in PlaybackSpeedPolicy.rates.filter { it != 1f }) assertFalse(PlaybackSpeedPolicy.allowAfr(true, rate))
        assertFalse(PlaybackSpeedPolicy.allowAfr(true, Float.NaN))
    }
}
