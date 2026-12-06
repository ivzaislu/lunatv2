package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class PlaybackPreferencesTest {
    @Test fun bufferProfilesAreValid() {
        BufferProfile.entries.forEach {
            assertTrue(it.maxMs >= it.minMs)
            assertTrue(it.minMs >= it.startMs)
            assertTrue(it.minMs >= it.rebufferMs)
        }
    }
    @Test fun defaultsAndBounds() {
        assertEquals(BufferProfile.BALANCED, PlaybackPreferences().buffer)
        assertEquals(2, PlaybackPreferences(osdSeconds = 0).normalized().osdSeconds)
        assertEquals(20, PlaybackPreferences(osdSeconds = 99).normalized().osdSeconds)
    }
    @Test fun retriesAreBounded() {
        assertEquals(1000L, PlaybackRecovery.delayMs(0))
        assertNull(PlaybackRecovery.delayMs(5))
        assertFalse(PlaybackRecovery.retryHttp(401))
        assertFalse(PlaybackRecovery.retryHttp(403))
        assertTrue(PlaybackRecovery.retryHttp(503))
    }
}
