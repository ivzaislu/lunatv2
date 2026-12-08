package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ArchiveSeekPolicyTest {
    private val programme = GuideProgramme(GuideChannelKey("source", "channel"), "past",
        1_800_000_000_000L, 1_800_003_600_000L, "Past programme")

    @Test fun minuteServerSeekUsesReachableOffsets() {
        assertEquals(3_540_000L, ArchiveSeekPolicy.serverLimit(programme, 60_000L))
        assertEquals(120_000L, ArchiveSeekPolicy.serverTarget(programme, 155_000L, 60_000L))
        assertEquals(180_000L, ArchiveSeekPolicy.moveTarget(programme, 120_000L, 1, 0L, 0L, null, 60_000L))
        assertEquals(60_000L, ArchiveSeekPolicy.moveTarget(programme, 120_000L, -1, 0L, 0L, null, 60_000L))
        assertEquals(130_000L, ArchiveSeekPolicy.moveTarget(programme, 120_000L, 1, 0L, 0L, 180_000L, 60_000L))
    }

    @Test fun durationAndTimestampAreProgrammeRelativeWithoutScaling() {
        assertEquals(3_600_000L, ArchiveSeekPolicy.duration(programme))
        assertEquals(programme.startMs + 10_000L, ArchiveSeekPolicy.timestamp(programme, 10_000L))
        assertEquals(programme.startMs, ArchiveSeekPolicy.timestamp(programme, -1))
        assertEquals(programme.endMs, ArchiveSeekPolicy.timestamp(programme, Long.MAX_VALUE))
    }

    @Test fun seekLimitUsesBothRealStreamAndEpgBounds() {
        assertEquals(3_600_000L, ArchiveSeekPolicy.seekLimit(programme, 7_200_000L, true, false))
        assertEquals(1_800_000L, ArchiveSeekPolicy.seekLimit(programme, 1_800_000L, true, false))
        assertEquals(1_800_000L, ArchiveSeekPolicy.move(programme, 1_800_000L, true, false, 1_799_000L, 1, 0))
        assertEquals(0L, ArchiveSeekPolicy.move(programme, 1_800_000L, true, false, 1_000L, -1, 0))
    }

    @Test fun refusesUnseekableUnknownOrSlidingWindow() {
        assertNull(ArchiveSeekPolicy.seekLimit(programme, null, true, false))
        assertNull(ArchiveSeekPolicy.seekLimit(programme, 0, true, false))
        assertNull(ArchiveSeekPolicy.seekLimit(programme, 3_600_000L, false, false))
        assertNull(ArchiveSeekPolicy.seekLimit(programme, 3_600_000L, true, true))
        assertNull(ArchiveSeekPolicy.move(programme, 3_600_000L, true, true, 0, 1, 0))
        assertFalse(SeekPolicy.showMediaSeek(PlaybackKind.ARCHIVE))
        assertFalse(SeekPolicy.showMediaSeek(PlaybackKind.LIVE))
    }
}
