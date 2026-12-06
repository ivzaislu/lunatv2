package app.lunatv.player.playback

import android.view.SurfaceView
import app.lunatv.core.PlayableStream
import app.lunatv.core.PlaybackKind
import app.lunatv.core.PlaybackPreferences
import kotlinx.coroutines.flow.StateFlow

enum class PlayPhase { IDLE, BUFFERING, PLAYING, PAUSED, ENDED, ERROR }
enum class PlayError { INVALID_STREAM, NETWORK, AUTHENTICATION, DECODER, OTHER }
data class PlaybackState(
    val phase: PlayPhase = PlayPhase.IDLE,
    val kind: PlaybackKind = PlaybackKind.LIVE,
    val error: PlayError? = null,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val seekable: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val pixelRatio: Float = 1f,
)

/** Main-thread interface, one instance per playback session/pane.
 * Provider resolution belongs to the controller, not the renderer.
 */
interface PlaybackEngine {
    val state: StateFlow<PlaybackState>
    fun attach(surface: SurfaceView?)
    fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long = 0)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun refreshState()
    fun stop()
    fun release()
}
