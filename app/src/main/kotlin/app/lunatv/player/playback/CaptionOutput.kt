package app.lunatv.player.playback

import androidx.media3.common.text.Cue
import kotlinx.coroutines.flow.StateFlow

/** Optional presentation adapter for engines that emit Media3-compatible subtitle cues. */
interface CaptionOutput {
    val captions: StateFlow<List<Cue>>
}
