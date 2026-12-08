package app.lunatv.player.playback

import app.lunatv.core.*
import org.junit.Assert.*
import org.junit.Test

class ArchiveHistoryTrackerTest {
    private val item = ArchiveHistoryItem.from(
        GuideProgramme(GuideChannelKey("source", "channel"), "past", 1_000L, 301_000L, "Past"), "Channel")

    @Test fun endedUnknownTimelineFlushesLastKnownCheckpoint() {
        val saved = mutableListOf<WatchProgress>()
        val tracker = ArchiveHistoryTracker(item) { saved.add(it) }
        val playback = PlaybackState(PlayPhase.PLAYING, PlaybackKind.ARCHIVE, durationMs = 180_000L)
        val state = SessionState(ConnectionStage.ACTIVE, playback, archiveOffsetMs = 120_000L)
        tracker.observe(state, 100L)
        tracker.observe(state.copy(playback = playback.copy(positionMs = 30_000L)), 200L)
        tracker.observe(state.copy(stage = ConnectionStage.FINISHED,
            playback = playback.copy(phase = PlayPhase.ENDED, dynamicWindow = true)), 300L)
        tracker.close()
        assertEquals(listOf(120_000L, 150_000L), saved.map { it.positionMs })
    }

    @Test fun recordsOnlyPlayingAndKeepsLastVerifiedOffset() {
        val saved = mutableListOf<WatchProgress>()
        val tracker = ArchiveHistoryTracker(item) { saved.add(it) }
        val playback = PlaybackState(PlayPhase.BUFFERING, PlaybackKind.ARCHIVE, durationMs = 180_000L)
        val state = SessionState(ConnectionStage.ACTIVE, playback, archiveOffsetMs = 120_000L)
        tracker.observe(state, 0L)
        assertTrue(saved.isEmpty())
        tracker.observe(state.copy(playback = playback.copy(phase = PlayPhase.PLAYING, positionMs = 10_000L)), 100L)
        tracker.observe(state.copy(playback = playback.copy(phase = PlayPhase.PLAYING, positionMs = 30_000L)), 16_000L)
        tracker.observe(state.copy(playback = playback.copy(phase = PlayPhase.PLAYING, dynamicWindow = true)), 32_000L)
        tracker.close()
        assertEquals(listOf(130_000L, 150_000L, 150_000L), saved.map { it.positionMs })
    }
}
