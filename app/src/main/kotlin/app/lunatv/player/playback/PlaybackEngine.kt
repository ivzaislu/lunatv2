package app.lunatv.player.playback

import android.view.SurfaceView
import app.lunatv.core.PlayableStream
import app.lunatv.core.PlaybackKind
import app.lunatv.core.PlaybackPreferences
import kotlinx.coroutines.flow.StateFlow

enum class PlayPhase { IDLE, BUFFERING, PLAYING, PAUSED, ENDED, ERROR }
enum class PlayError { INVALID_STREAM, NETWORK, AUTHENTICATION, DECODER, OTHER }
enum class TrackKind { AUDIO, SUBTITLE }
data class TrackChoice(val epoch: Long, val group: Int, val index: Int, val kind: TrackKind,
                       val label: String, val language: String?, val selected: Boolean, val identity: TrackIdentity? = null)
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
    val tracks: List<TrackChoice> = emptyList(),
    val frameRate: Float? = null,
    val audioCodec: String? = null,
    val videoCodec: String? = null,
    val bufferedMs: Long = 0,
    val playbackExpected: Boolean = false,
    val videoBitrate: Int? = null,
    val droppedFrames: Int? = null,
    val videoDecoder: String? = null,
    val audioDecoder: String? = null,
    val audioSampleRate: Int? = null,
    val audioChannels: Int? = null,
    val speed: Float = 1f,
    val canSetSpeed: Boolean = false,
    val manualTracks: Set<TrackKind> = emptySet(),
    val subtitlesDisabled: Boolean = true,
    val audioPreference: app.lunatv.core.AudioLanguage = app.lunatv.core.AudioLanguage.AUTO,
    val subtitlePreference: app.lunatv.core.SubtitleLanguage = app.lunatv.core.SubtitleLanguage.OFF,
    val renderedFramesPerSecond: Double? = null,
    val downloadBitsPerSecond: Double? = null,
    val downloadedBytes: Long? = null,
    val estimatedBandwidthBitsPerSecond: Long? = null,
    val dynamicWindow: Boolean = false,
    val audioFailure: Boolean = false,
    val configuredPcmChannels: Int? = null,
    val configuredEncodedAudio: Boolean = false,
    // Numeric transport classification only; no URLs, messages or header values.
    val httpStatus: Int? = null,
    val serverDeferredRetry: Boolean = false,
)

/** Presentation-only projection when no timeline or diagnostics are visible.
 * Engine/session retain full state for watchdog, history and actual seek commands. */
internal fun SessionState.withoutMotion(): SessionState = copy(playback = playback.copy(
    positionMs = 0L, bufferedMs = 0L, droppedFrames = null, renderedFramesPerSecond = null,
    downloadBitsPerSecond = null, downloadedBytes = null, estimatedBandwidthBitsPerSecond = null
))

/** Main-thread interface, one instance per playback session/pane.
 * Provider resolution belongs to the controller, not the renderer.
 */
interface PlaybackEngine {
    val state: StateFlow<PlaybackState>
    fun attach(surface: SurfaceView?)
    fun detach(surface: SurfaceView) { attach(null) }
    fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long = 0)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun selectTrack(kind: TrackKind, choice: TrackChoice?): Boolean = false
    fun setAudioLanguage(value: app.lunatv.core.AudioLanguage): Boolean = false
    fun setSubtitleLanguage(value: app.lunatv.core.SubtitleLanguage): Boolean = false
    fun setPlaybackSpeed(speed: Float) {}
    fun setQuality(quality: app.lunatv.core.VideoQuality) {}
    fun refreshState()
    fun stop()
    fun release()
}
