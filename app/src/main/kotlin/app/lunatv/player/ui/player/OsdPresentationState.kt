package app.lunatv.player.ui.player

import app.lunatv.core.PlaybackKind
import app.lunatv.player.playback.PlaybackState
import app.lunatv.player.playback.SessionState

/** Parent controls retain all operational fields (including tracks, duration,
 * connection stage and seek capability). Only diagnostic/motion values are
 * removed; real-time commands still read the actual session. */
internal fun SessionState.osdControlsState(): SessionState = copy(playback = playback.copy(
    positionMs = 0L, bufferedMs = 0L, droppedFrames = null, renderedFramesPerSecond = null,
    downloadBitsPerSecond = null, downloadedBytes = null, estimatedBandwidthBitsPerSecond = null,
    videoBitrate = null, videoDecoder = null, audioDecoder = null, videoCodec = null,
    audioSampleRate = null, audioChannels = null, configuredPcmChannels = null,
    configuredEncodedAudio = false
))

internal data class OsdInfoState(val kind: PlaybackKind, val height: Int,
                                 val frameRate: Float?, val audioCodec: String?)

internal fun PlaybackState.osdInfoState() = OsdInfoState(kind, height, frameRate, audioCodec)

internal data class OsdTimelineState(
    val positionMs: Long, val durationMs: Long?, val bufferedMs: Long,
    val seekable: Boolean, val dynamicWindow: Boolean,
    val archiveOffsetMs: Long, val archiveServerSeek: Boolean, val archiveServerSeekStepMs: Long
)

internal fun SessionState.osdTimelineState() = OsdTimelineState(
    playback.positionMs, playback.durationMs, playback.bufferedMs,
    playback.seekable, playback.dynamicWindow, archiveOffsetMs,
    archiveServerSeek, archiveServerSeekStepMs
)
