package app.lunatv.player.playback

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.lunatv.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@OptIn(UnstableApi::class)
class Media3Engine(context: Context) : PlaybackEngine {
    private val app = context.applicationContext
    private val mutable = MutableStateFlow(PlaybackState())
    override val state = mutable.asStateFlow()
    private var player: ExoPlayer? = null
    private var surface: SurfaceView? = null
    private var released = false
    private var kind = PlaybackKind.LIVE
    private var failure: PlayError? = null

    private fun main() { check(Looper.myLooper() == Looper.getMainLooper()) }
    override fun attach(surface: SurfaceView?) {
        main()
        if (released || this.surface === surface) return
        this.surface?.let { player?.clearVideoSurfaceView(it) }
        this.surface = surface
        surface?.let { player?.setVideoSurfaceView(it) }
    }

    override fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long) {
        main()
        check(!released)
        disposePlayer()
        this.kind = kind
        failure = null
        val uri = Uri.parse(stream.url)
        if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank()) {
            mutable.value = PlaybackState(PlayPhase.ERROR, kind, PlayError.INVALID_STREAM)
            return
        }
        try {
            val userAgent = stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "LunaTV"
            val headers = stream.headers.filterKeys { !it.equals("User-Agent", true) }
            val http = DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(false)
            val dataSource = DefaultDataSource.Factory(app, http)
            val buffer = preferences.buffer
            val load = DefaultLoadControl.Builder()
                .setBufferDurationsMs(buffer.minMs, buffer.maxMs, buffer.startMs, buffer.rebufferMs)
                .setPrioritizeTimeOverSizeThresholds(true).build()
            val renderers = DefaultRenderersFactory(app).setEnableDecoderFallback(preferences.decoderFallback)
            val p = ExoPlayer.Builder(app, renderers)
                .setLoadControl(load)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
                .build()
            player = p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            p.setHandleAudioBecomingNoisy(true)
            val tracks = p.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE, preferences.quality.maxHeight)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, preferences.subtitleLanguage == SubtitleLanguage.OFF)
            preferences.audioLanguage.tag?.let { tracks.setPreferredAudioLanguage(it) }
            preferences.subtitleLanguage.tag?.let { tracks.setPreferredTextLanguage(it) }
            p.trackSelectionParameters = tracks.build()
            surface?.let { p.setVideoSurfaceView(it) }
            p.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (this@Media3Engine.player === player) refreshState()
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (this@Media3Engine.player !== p) return
                    val httpStatus = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                    failure = when {
                        httpStatus == 401 || httpStatus == 403 -> PlayError.AUTHENTICATION
                        httpStatus != null -> if (PlaybackRecovery.retryHttp(httpStatus)) PlayError.NETWORK else PlayError.OTHER
                        error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) -> PlayError.NETWORK
                        error.errorCode in 4000..4999 -> PlayError.DECODER
                        else -> PlayError.OTHER
                    }
                    refreshState()
                }
            })
            val item = MediaItem.Builder().setUri(uri).apply {
                stream.mimeType?.let { setMimeType(it) }
            }.build()
            p.setMediaItem(item)
            if (kind != PlaybackKind.LIVE && startMs > 0) p.seekTo(startMs)
            p.playWhenReady = true
            mutable.value = PlaybackState(PlayPhase.BUFFERING, kind)
            p.prepare()
        } catch (_: Exception) {
            disposePlayer()
            mutable.value = PlaybackState(PlayPhase.ERROR, kind, PlayError.OTHER)
        }
    }
    override fun pause() { main(); player?.pause(); refreshState() }
    override fun resume() { main(); player?.play(); refreshState() }
    override fun seekTo(positionMs: Long) {
        main()
        val p = player ?: return
        if (p.isCurrentMediaItemSeekable) p.seekTo(positionMs.coerceAtLeast(0).let { pos ->
            if (p.duration > 0) pos.coerceAtMost(p.duration) else pos
        })
        refreshState()
    }
    override fun refreshState() {
        main()
        val p = player ?: return
        val phase = when {
            failure != null -> PlayPhase.ERROR
            p.playbackState == Player.STATE_BUFFERING -> PlayPhase.BUFFERING
            p.playbackState == Player.STATE_ENDED -> PlayPhase.ENDED
            p.isPlaying -> PlayPhase.PLAYING
            p.playbackState == Player.STATE_READY -> PlayPhase.PAUSED
            else -> PlayPhase.IDLE
        }
        val size = p.videoSize
        mutable.value = PlaybackState(phase, kind, failure, p.currentPosition.coerceAtLeast(0),
            p.duration.takeIf { it > 0 && it != C.TIME_UNSET }, p.isCurrentMediaItemSeekable,
            size.width, size.height, size.pixelWidthHeightRatio)
    }
    private fun disposePlayer() {
        val p = player
        player = null
        p?.release()
    }
    override fun stop() { main(); disposePlayer(); failure = null; mutable.value = PlaybackState() }
    override fun release() { main(); if (!released) { stop(); surface = null; released = true } }
}
