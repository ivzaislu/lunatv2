package app.lunatv.player.ui.player

import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.SubtitleView
import androidx.media3.common.text.Cue
import app.lunatv.player.playback.CaptionOutput
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import app.lunatv.core.PictureMode
import app.lunatv.core.SubtitleTextSize
import app.lunatv.player.playback.PlaybackEngine
import app.lunatv.player.playback.PlaybackState

/** Only display geometry reaches the host; position, buffer and diagnostics
 * must not invalidate its AndroidView parameters. Preserve the old fallback. */
internal fun PlaybackState.videoAspectRatio(): Float =
    if (width > 0 && height > 0) width.toFloat() * pixelRatio / height else 16f / 9f

internal data class VideoHostInputs(val aspectRatio: Float, val picture: PictureMode,
                                    val subtitleSize: SubtitleTextSize, val cues: List<Cue>)
internal data class VideoHostChanges(val aspect: Boolean, val resize: Boolean,
                                     val embeddedSizes: Boolean, val textSize: Boolean, val cues: Boolean)

/** One tracker per actual Android view, including its initial configuration.
 * The engine publishes immutable cue lists. No bitmap/text copying is needed. */
internal class VideoHostUpdateTracker {
    private var previous: VideoHostInputs? = null

    fun next(value: VideoHostInputs): VideoHostChanges {
        val old = previous
        previous = value
        return VideoHostChanges(
            aspect = old?.aspectRatio != value.aspectRatio,
            resize = old?.picture != value.picture,
            embeddedSizes = old?.subtitleSize?.preserveEmbeddedFontSizes != value.subtitleSize.preserveEmbeddedFontSizes,
            textSize = old?.subtitleSize?.scale != value.subtitleSize.scale,
            cues = old?.cues != value.cues)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoHost(engine: PlaybackEngine, aspectRatio: Float, picture: PictureMode, modifier: Modifier = Modifier, subtitleSize: SubtitleTextSize = SubtitleTextSize.NORMAL) {
    val output = engine as? CaptionOutput
    val cues = if (output != null) output.captions.collectAsStateWithLifecycle().value else emptyList<Cue>()
    AndroidView(
        factory = { context ->
            AspectRatioFrameLayout(context).apply {
                tag = VideoHostUpdateTracker()
                val surface = SurfaceView(context)
                addView(surface, FrameLayout.LayoutParams(-1, -1))
                addView(SubtitleView(context), FrameLayout.LayoutParams(-1, -1))
                engine.attach(surface)
            }
        },
        onRelease = { frame -> engine.detach(frame.getChildAt(0) as SurfaceView) },
        update = { frame ->
            val changes = (frame.tag as VideoHostUpdateTracker).next(
                VideoHostInputs(aspectRatio, picture, subtitleSize, cues))
            if (changes.embeddedSizes || changes.textSize || changes.cues) {
                (frame.getChildAt(1) as SubtitleView).apply {
                    if (changes.embeddedSizes) setApplyEmbeddedFontSizes(subtitleSize.preserveEmbeddedFontSizes)
                    if (changes.textSize) setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleSize.scale)
                    if (changes.cues) setCues(cues)
                }
            }
            if (changes.resize) frame.resizeMode = when (picture) {
                PictureMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                PictureMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                PictureMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            if (changes.aspect) frame.setAspectRatio(aspectRatio)
        },
        modifier = modifier,
    )
}
