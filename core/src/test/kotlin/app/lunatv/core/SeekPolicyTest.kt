package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class SeekPolicyTest {
    @Test fun liveStreamBufferIsNotAMediaSeekTimeline() {
        assertFalse(SeekPolicy.showMediaSeek(PlaybackKind.LIVE))
        assertTrue(SeekPolicy.showMediaSeek(PlaybackKind.VOD))
        assertTrue(SeekPolicy.showMediaSeek(PlaybackKind.RECORDING))
    }
    @Test fun stepsAccelerate() {
        assertEquals(10000L, SeekPolicy.stepMs(0))
        assertEquals(30000L, SeekPolicy.stepMs(1500))
        assertEquals(60000L, SeekPolicy.stepMs(4000))
        assertEquals(180000L, SeekPolicy.stepMs(9000))
    }
    @Test fun clampsAtBothEnds() {
        assertEquals(0L, SeekPolicy.move(3000, 100000, -1, 0))
        assertEquals(100000L, SeekPolicy.move(95000, 100000, 1, 0))
        assertEquals(0L, SeekPolicy.move(1000, 0, 1, 0))
        assertEquals(Long.MAX_VALUE, SeekPolicy.move(Long.MAX_VALUE - 1, Long.MAX_VALUE, 1, 9000))
    }
    @Test fun successiveStepsUsePreviewRatherThanPlaybackPosition() {
        val first = SeekPolicy.move(20000, 7200000, 1, 0)
        assertEquals(30000L, first)
        assertEquals(60000L, SeekPolicy.move(first, 7200000, 1, 2000))
    }
}
