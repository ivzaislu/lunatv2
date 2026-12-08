package app.lunatv.player.playback

import app.lunatv.core.*
import org.junit.Assert.*
import org.junit.Test

class HistoryTrackerTest {
    @Test fun errorsAndBufferingDoNotRecordHistory() {
        val saved = mutableListOf<WatchProgress>()
        val tracker = HistoryTracker(LibraryItem(LibraryKey("a", MediaKind.LIVE, "channel"), "Title")) { saved.add(it) }
        tracker.observe(PlaybackState(phase = PlayPhase.BUFFERING), 0)
        tracker.observe(PlaybackState(phase = PlayPhase.ERROR), 100)
        tracker.close()
        assertTrue(saved.isEmpty())
    }
    @Test fun unknownAndDynamicTimelineDoNotReplaceLastVerifiedVodPosition() {
        val saved = mutableListOf<WatchProgress>()
        val tracker = HistoryTracker(LibraryItem(LibraryKey("a", MediaKind.EPISODE, "12:42"), "Episode")) { saved.add(it) }
        val state = PlaybackState(phase = PlayPhase.PLAYING, kind = PlaybackKind.VOD,
            seekable = true, durationMs = 120_000L, positionMs = 45_000L)
        tracker.observe(state, 0)
        tracker.observe(state.copy(positionMs = 0L, durationMs = null), 16_000)
        tracker.observe(state.copy(positionMs = 90_000L, dynamicWindow = true), 17_000)
        tracker.close()
        assertEquals(listOf(45_000L, 45_000L), saved.map { it.positionMs })
        assertTrue(saved.all { it.durationMs == 120_000L })
    }

    @Test fun liveIsRecordedOnceAndVodProgressIsCheckpointed() {
        val saved = mutableListOf<WatchProgress>()
        val tracker = HistoryTracker(LibraryItem(LibraryKey("a", MediaKind.MOVIE, "m"), "Title")) { saved.add(it) }
        val state = PlaybackState(phase = PlayPhase.PLAYING, kind = PlaybackKind.VOD, seekable = true, durationMs = 120_000L)
        tracker.observe(state, 0)
        tracker.observe(state.copy(positionMs = 20_000), 16_000)
        tracker.observe(state.copy(positionMs = 35_000), 17_000)
        tracker.close()
        assertEquals(listOf(0L, 20_000L, 35_000L), saved.map { it.positionMs })
    }
}
