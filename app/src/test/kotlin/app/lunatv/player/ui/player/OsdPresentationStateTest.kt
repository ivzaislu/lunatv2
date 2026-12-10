package app.lunatv.player.ui.player

import app.lunatv.core.PlaybackKind
import app.lunatv.player.playback.*
import org.junit.Assert.*
import org.junit.Test

class OsdPresentationStateTest {
    private val initial = SessionState(ConnectionStage.ACTIVE,
        PlaybackState(phase = PlayPhase.PLAYING, kind = PlaybackKind.ARCHIVE,
            durationMs = 120000, seekable = true, width = 1920, height = 1080,
            frameRate = 25f, audioCodec = "audio/aac"), attempt = 1,
        archiveOffsetMs = 5000, archiveServerSeek = true, archiveServerSeekStepMs = 60000)

    @Test fun motionAndStatisticsDoNotInvalidateControlsOrHeader() {
        val next = initial.copy(playback = initial.playback.copy(positionMs = 300,
            bufferedMs = 5000, droppedFrames = 2, downloadedBytes = 3000,
            renderedFramesPerSecond = 25.0, estimatedBandwidthBitsPerSecond = 100000L,
            videoBitrate = 10000, videoDecoder = "decoder", audioSampleRate = 48000))
        assertEquals(initial.osdControlsState(), next.osdControlsState())
        assertEquals(initial.playback.osdInfoState(), next.playback.osdInfoState())
        assertNotEquals(initial.osdTimelineState(), next.osdTimelineState())
        assertEquals(300L, next.osdTimelineState().positionMs)
        assertEquals(5000L, next.osdTimelineState().bufferedMs)
        assertEquals(300L, next.playback.positionMs)
    }

    @Test fun connectionTracksAndSeekCapabilityRemainVisibleToControls() {
        val track = TrackChoice(1, 0, 0, TrackKind.AUDIO, "Audio", null, true)
        val changed = initial.copy(stage = ConnectionStage.RETRY_WAIT, attempt = 2,
            playback = initial.playback.copy(tracks = listOf(track), seekable = false))
        val controls = changed.osdControlsState()
        assertTrue(controls.waiting)
        assertEquals(2, controls.attempt)
        assertEquals(listOf(track), controls.playback.tracks)
        assertFalse(controls.playback.seekable)
        assertNotEquals(initial.osdControlsState(), controls)
    }

    @Test fun archiveTimelineKeepsOffsetAndPositionFromSameSnapshot() {
        val next = initial.copy(archiveOffsetMs = 60000,
            playback = initial.playback.copy(positionMs = 2000, bufferedMs = 3000))
        val timeline = next.osdTimelineState()
        assertEquals(60000L, timeline.archiveOffsetMs)
        assertEquals(2000L, timeline.positionMs)
        assertEquals(3000L, timeline.bufferedMs)
        assertEquals(60000L, timeline.archiveServerSeekStepMs)
        assertTrue(timeline.archiveServerSeek)
        assertEquals(timeline, next.copy(playback = next.playback.copy(droppedFrames = 4,
            videoBitrate = 5000)).osdTimelineState())
    }

    @Test fun changedChannelTechnicalFieldsStillInvalidateHeader() {
        val next = initial.playback.copy(height = 720, frameRate = 50f, audioCodec = "audio/ac3")
        assertNotEquals(initial.playback.osdInfoState(), next.osdInfoState())
    }
}
