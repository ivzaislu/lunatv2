package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class SessionPolicyTest {
    @Test fun reconnectIsLimitedAndOnlyForTransientFailures() {
        assertEquals(1000L, SessionPolicy.retryDelay(0, true, false))
        assertEquals(15000L, SessionPolicy.retryDelay(4, true, false))
        assertNull(SessionPolicy.retryDelay(5, true, false))
        assertNull(SessionPolicy.retryDelay(0, false, false))
        assertEquals(1000L, SessionPolicy.retryDelay(0, false, true))
    }
    @Test fun reconnectUsesLiveEdgeOrFinitePosition() {
        assertEquals(0L, SessionPolicy.resumePosition(PlaybackKind.LIVE, 30000, 10000))
        assertEquals(30000L, SessionPolicy.resumePosition(PlaybackKind.VOD, 30000, 10000))
        assertEquals(5000L, SessionPolicy.resumePosition(PlaybackKind.VOD, 5000, 10000))
        assertEquals(10000L, SessionPolicy.resumePosition(PlaybackKind.ARCHIVE, null, 10000))
    }
}
