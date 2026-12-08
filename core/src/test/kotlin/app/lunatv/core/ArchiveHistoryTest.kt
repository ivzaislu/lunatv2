package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ArchiveHistoryTest {
    private val channel = GuideChannelKey("source", "channel")
    private val programme = GuideProgramme(channel, "id", 100_000L, 400_000L, "Programme")
    private val key = ArchiveHistoryItem.from(programme, "Channel").key

    @Test fun identityIncludesOriginalTimeAndChannel() {
        assertEquals(key.digest, ArchiveHistoryItem.from(programme.copy(title = "Renamed"), "New").key.digest)
        assertNotEquals(key.digest, key.copy(startMs = key.startMs + 1000L).digest)
        assertNotEquals(key.digest, key.copy(channel = GuideChannelKey("source", "another")).digest)
    }

    @Test fun progressUsesSegmentAndDoesNotInventSlidingWindowPositions() {
        val result = ArchiveHistoryPolicy.progress(key, 120_000L, 30_000L, 180_000L, false)!!
        assertEquals(150_000L, result.resumeMs)
        assertEquals(300_000L, result.durationMs)
        assertFalse(result.completed)
        assertNull(ArchiveHistoryPolicy.progress(key, 120_000L, 30_000L, null, false))
        assertNull(ArchiveHistoryPolicy.progress(key, 120_000L, 30_000L, 180_000L, true))
        assertFalse(ArchiveHistoryPolicy.progress(key, 0L, 40_000L, 40_000L, false)!!.completed)
        assertTrue(ArchiveHistoryPolicy.progress(key, 120_000L, 180_000L, 180_000L, false)!!.completed)
    }
}
