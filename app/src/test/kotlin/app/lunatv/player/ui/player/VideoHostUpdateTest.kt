package app.lunatv.player.ui.player

import android.app.Application
import androidx.media3.common.text.Cue
import app.lunatv.core.PictureMode
import app.lunatv.core.SubtitleTextSize
import app.lunatv.player.playback.PlaybackState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class VideoHostUpdateTest {
    private val none = VideoHostChanges(false, false, false, false, false)
    private val all = VideoHostChanges(true, true, true, true, true)
    private val initial = VideoHostInputs(16f / 9f, PictureMode.FIT, SubtitleTextSize.NORMAL, emptyList())

    @Test fun motionDoesNotChangeDisplayGeometry() {
        val state = PlaybackState(width = 1920, height = 1080)
        val later = state.copy(positionMs = 3000, bufferedMs = 6000, droppedFrames = 5,
            downloadedBytes = 5000, renderedFramesPerSecond = 25.0)
        assertEquals(16f / 9f, state.videoAspectRatio(), 0.0001f)
        assertEquals(state.videoAspectRatio(), later.videoAspectRatio(), 0f)
        assertEquals(16f / 9f, PlaybackState().videoAspectRatio(), 0f)
        assertEquals(4f / 3f, state.copy(width = 720, height = 576,
            pixelRatio = 16f / 15f).videoAspectRatio(), 0.0001f)
    }

    @Test fun onlyChangedPropertiesAreAppliedAndNewViewReceivesFullConfiguration() {
        val tracker = VideoHostUpdateTracker()
        assertEquals(all, tracker.next(initial))
        assertEquals(none, tracker.next(initial.copy()))
        val ratio = initial.copy(aspectRatio = 4f / 3f)
        assertEquals(none.copy(aspect = true), tracker.next(ratio))
        val zoom = ratio.copy(picture = PictureMode.ZOOM)
        assertEquals(none.copy(resize = true), tracker.next(zoom))
        val size = SubtitleTextSize.entries.first { it != SubtitleTextSize.NORMAL }
        val sized = zoom.copy(subtitleSize = size)
        assertEquals(none.copy(
            embeddedSizes = size.preserveEmbeddedFontSizes != zoom.subtitleSize.preserveEmbeddedFontSizes,
            textSize = size.scale != zoom.subtitleSize.scale), tracker.next(sized))
        assertEquals(none, tracker.next(sized))
        assertEquals(all, VideoHostUpdateTracker().next(sized))
    }

    @Test fun newCuesAndClearingSubtitlesDoNotReapplyGeometryOrSizing() {
        val tracker = VideoHostUpdateTracker()
        tracker.next(initial)
        val caption = initial.copy(cues = listOf(Cue.Builder().setText("Caption").build()))
        assertEquals(none.copy(cues = true), tracker.next(caption))
        assertEquals(none, tracker.next(caption.copy(cues = caption.cues.toList())))
        assertEquals(none.copy(cues = true), tracker.next(initial))
        assertEquals(none, tracker.next(initial))
    }
}
