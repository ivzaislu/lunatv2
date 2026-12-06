package app.lunatv.player.ui.player

import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoHost(engine: PlaybackEngine, state: PlaybackState, picture: PictureMode, modifier: Modifier = Modifier, subtitleSize: SubtitleTextSize = SubtitleTextSize.NORMAL) {
    val output = engine as? CaptionOutput
    val cues = if (output != null) output.captions.collectAsStateWithLifecycle().value else emptyList<Cue>()
    AndroidView(
        factory = { context ->
            AspectRatioFrameLayout(context).apply {
                val surface = SurfaceView(context)
                addView(surface, FrameLayout.LayoutParams(-1, -1))
                addView(SubtitleView(context), FrameLayout.LayoutParams(-1, -1))
                engine.attach(surface)
            }
        },
        onRelease = { frame -> engine.detach(frame.getChildAt(0) as SurfaceView) },
        update = { frame ->
            (frame.getChildAt(1) as SubtitleView).apply {
                setApplyEmbeddedFontSizes(subtitleSize.preserveEmbeddedFontSizes)
                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleSize.scale)
                setCues(cues)
            }
            frame.resizeMode = when (picture) {
                PictureMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                PictureMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                PictureMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            frame.setAspectRatio(if (state.width > 0 && state.height > 0)
                state.width.toFloat() * state.pixelRatio / state.height else 16f / 9f)
        },
        modifier = modifier,
    )
}
