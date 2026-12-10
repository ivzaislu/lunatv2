package app.lunatv.player.playback

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlaybackException
import java.util.concurrent.atomic.AtomicReference
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DecoderCounters
import java.util.concurrent.atomic.AtomicLong
import android.os.SystemClock
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.lunatv.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@OptIn(UnstableApi::class)
class Media3Engine(context: Context) : PlaybackEngine, CaptionOutput {
    private val app = context.applicationContext
    private val mutable = MutableStateFlow(PlaybackState())
    override val state = mutable.asStateFlow()
    private var player: ExoPlayer? = null
    private var surface: SurfaceView? = null
    private var released = false
    private var kind = PlaybackKind.LIVE
    private var audioPreference = AudioLanguage.AUTO
    private var subtitlePreference = SubtitleLanguage.OFF
    private var failure: PlayError? = null
    private var failureHttpStatus: Int? = null
    private var serverDeferredRetry = false
    private var audioFailure = false
    private var configuredAudio: AtomicReference<ConfiguredAudioOutput?>? = null
    private var trackEpoch = 0L
    private var trackSnapshot: TrackSnapshot? = null
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var receivedBytes: AtomicLong? = null
    private var estimatedBandwidth: Long? = null
    private val downloadRate = CounterRate()
    private val renderRate = CounterRate()
    private var previousCounters: DecoderCounters? = null
    private val captionState = MutableStateFlow<List<Cue>>(emptyList())
    override val captions = captionState.asStateFlow()

    private fun main() { check(Looper.myLooper() == Looper.getMainLooper()) }
    override fun attach(surface: SurfaceView?) {
        main()
        if (released || this.surface === surface) return
        this.surface?.let { player?.clearVideoSurfaceView(it) }
        this.surface = surface
        renderRate.reset()
        surface?.let { player?.setVideoSurfaceView(it) }
    }

    override fun detach(surface: SurfaceView) {
        main()
        if (this.surface === surface) attach(null)
    }

    override fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long) {
        main()
        check(!released)
        disposePlayer()
        this.kind = kind
        audioPreference = preferences.audioLanguage
        subtitlePreference = preferences.subtitleLanguage
        failure = null
        failureHttpStatus = null
        serverDeferredRetry = false
        audioFailure = false
        val uri = Uri.parse(stream.url)
        if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank()) {
            mutable.value = PlaybackState(PlayPhase.ERROR, kind, PlayError.INVALID_STREAM)
            return
        }
        try {
            val userAgent = stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "LunaTV"
            val headers = stream.headers.filterKeys { !it.equals("User-Agent", true) }
            // A counter belongs to this exact player instance; old callbacks cannot contaminate a new stream.
            val bytes = AtomicLong()
            receivedBytes = bytes
            val listener = object : TransferListener {
                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
                override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    if (isNetwork && bytesTransferred > 0) bytes.addAndGet(bytesTransferred.toLong())
                }
            }
            val dataSource: DataSource.Factory = if (kind == PlaybackKind.ARCHIVE) {
                // Check every HTTP request including playlist children and redirect hops.
                // Do not allow archive manifests to open local file/content data sources.
                OkHttpDataSource.Factory(ArchiveHttp.client(stream.url, headers.keys))
                    .setUserAgent(userAgent)
                    .setDefaultRequestProperties(headers)
                    .setTransferListener(listener)
            } else {
                val http = DefaultHttpDataSource.Factory()
                    .setTransferListener(listener)
                    .setUserAgent(userAgent)
                    .setDefaultRequestProperties(headers)
                    .setConnectTimeoutMs(15000)
                    .setReadTimeoutMs(20000)
                    .setAllowCrossProtocolRedirects(false)
                DefaultDataSource.Factory(app, http)
            }
            val buffer = preferences.buffer
            val load = DefaultLoadControl.Builder()
                .setBufferDurationsMs(buffer.minMs, buffer.maxMs, buffer.startMs, buffer.rebufferMs)
                .setPrioritizeTimeOverSizeThresholds(true).build()
            val output = AtomicReference<ConfiguredAudioOutput?>(null)
            configuredAudio = output
            val renderers = AudioRenderers(app, preferences) { output.set(it) }
            val mediaSources = DefaultMediaSourceFactory(dataSource)
            if (stream.refreshableLink) {
                // Let the owning session re-resolve an expired URL instead of
                // repeatedly loading the same refused URL. Other providers keep
                // Media3's existing policy.
                mediaSources.setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
                    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                        val response = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }
                            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                        if (response != null && (response.responseCode in setOf(401, 403, 429) ||
                                response.headerFields.keys.any { it.equals("Retry-After", ignoreCase = true) }))
                            return C.TIME_UNSET
                        return super.getRetryDelayMsFor(loadErrorInfo)
                    }
                    override fun getFallbackSelectionFor(fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
                        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): LoadErrorHandlingPolicy.FallbackSelection? {
                        val response = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }
                            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                        if (response != null && (response.responseCode in setOf(401, 403, 429) ||
                                response.headerFields.keys.any { it.equals("Retry-After", ignoreCase = true) }))
                            return null
                        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
                    }
                })
            }
            val p = ExoPlayer.Builder(app, renderers)
                .setLoadControl(load)
                .setMediaSourceFactory(mediaSources)
                .build()
            player = p
            p.addAnalyticsListener(object : AnalyticsListener {
                override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int,
                    totalBytesLoaded: Long, bitrateEstimate: Long) {
                    if (this@Media3Engine.player === p) estimatedBandwidth = bitrateEstimate.takeIf { it > 0 }
                }
                override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                    if (this@Media3Engine.player === p) { videoDecoder = decoderName; renderRate.reset() }
                }
                override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                    if (this@Media3Engine.player === p) audioDecoder = decoderName
                }
                override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                    if (this@Media3Engine.player === p && videoDecoder == decoderName) videoDecoder = null
                }
                override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                    if (this@Media3Engine.player === p && audioDecoder == decoderName) audioDecoder = null
                }
            })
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
                override fun onTracksChanged(tracks: Tracks) {
                    if (this@Media3Engine.player === p) { trackEpoch++; trackSnapshot = null }
                    // onEvents delivers the consolidated update after the individual callbacks.
                }
                override fun onCues(cueGroup: CueGroup) {
                    if (this@Media3Engine.player === p) captionState.value = cueGroup.cues
                }
                override fun onEvents(player: Player, events: Player.Events) {
                    if (this@Media3Engine.player === player) refreshState()
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (this@Media3Engine.player !== p) return
                    val response = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                    val httpStatus = response?.responseCode
                    failureHttpStatus = httpStatus
                    serverDeferredRetry = stream.refreshableLink && (httpStatus == 429 ||
                        response?.headerFields?.keys?.any { it.equals("Retry-After", ignoreCase = true) } == true)
                    val renderer = error as? ExoPlaybackException
                    audioFailure = error.errorCode in 5001..5004 ||
                        (renderer?.type == ExoPlaybackException.TYPE_RENDERER &&
                            (renderer.rendererFormat?.sampleMimeType?.let { MimeTypes.isAudio(it) } == true ||
                                renderer.rendererName?.contains("Audio", ignoreCase = true) == true))
                    failure = when {
                        httpStatus == 401 || httpStatus == 403 -> PlayError.AUTHENTICATION
                        httpStatus != null -> if (PlaybackRecovery.retryHttp(httpStatus)) PlayError.NETWORK else PlayError.OTHER
                        error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) -> PlayError.NETWORK
                        audioFailure || error.errorCode in 4000..4999 -> PlayError.DECODER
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
        if (p.isCurrentMediaItemSeekable) {
            renderRate.reset()
            p.seekTo(positionMs.coerceAtLeast(0).let { pos ->
                if (p.duration > 0) pos.coerceAtMost(p.duration) else pos
            })
        }
        refreshState()
    }
    override fun selectTrack(kind: TrackKind, choice: TrackChoice?): Boolean {
        main()
        val p = player ?: return false
        val type = if (kind == TrackKind.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val builder = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (choice == null) {
            builder.setTrackTypeDisabled(type, kind == TrackKind.SUBTITLE)
        } else {
            if (choice.kind != kind || choice.epoch != trackEpoch) return false
            val group = p.currentTracks.groups.getOrNull(choice.group) ?: return false
            if (group.type != type || choice.index !in 0 until group.length || !group.isTrackSupported(choice.index)) return false
            builder.setTrackTypeDisabled(type, false)
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(choice.index)))
        }
        p.trackSelectionParameters = builder.build()
        if (kind == TrackKind.SUBTITLE && choice == null) captionState.value = emptyList()
        refreshState()
        return true
    }
    override fun setAudioLanguage(value: AudioLanguage): Boolean {
        main()
        val p = player ?: return false
        if (!p.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return false
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setPreferredAudioLanguage(value.tag).build()
        audioPreference = value
        refreshState()
        return true
    }
    override fun setSubtitleLanguage(value: SubtitleLanguage): Boolean {
        main()
        val p = player ?: return false
        if (!p.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return false
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, value == SubtitleLanguage.OFF)
            .setPreferredTextLanguage(value.tag).build()
        subtitlePreference = value
        if (value == SubtitleLanguage.OFF) captionState.value = emptyList()
        refreshState()
        return true
    }
    override fun setPlaybackSpeed(speed: Float) {
        main()
        val p = player ?: return
        if (!p.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return
        val supported = PlaybackSpeedPolicy.supported(kind, p.isCurrentMediaItemSeekable,
            p.duration.takeIf { it > 0 && it != C.TIME_UNSET }, true)
        p.setPlaybackSpeed(PlaybackSpeedPolicy.effective(speed, supported))
        refreshState()
    }
    override fun setQuality(quality: VideoQuality) {
        main()
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO).setMaxVideoSize(Int.MAX_VALUE, quality.maxHeight).build()
        refreshState()
    }

    private data class TrackSnapshot(val epoch: Long, val tracks: Tracks,
        val parameters: TrackSelectionParameters, val choices: List<TrackChoice>,
        val manual: Set<TrackKind>, val subtitlesDisabled: Boolean)

    /** Media3 track groups and selection parameters are immutable. Rebuild only
     * on track/parameter changes, including commands issued before onEvents. */
    private fun trackInfo(p: ExoPlayer): TrackSnapshot {
        val tracks = p.currentTracks
        val params = p.trackSelectionParameters
        trackSnapshot?.let { saved ->
            if (saved.epoch == trackEpoch && saved.tracks === tracks &&
                (saved.parameters === params || saved.parameters == params)) return saved
        }
        return TrackSnapshot(trackEpoch, tracks, params, choices(tracks), manualKinds(tracks, params),
            C.TRACK_TYPE_TEXT in params.disabledTrackTypes).also { trackSnapshot = it }
    }

    private fun manualKinds(tracks: Tracks, params: TrackSelectionParameters): Set<TrackKind> = TrackKind.entries.filter { kind ->
        val type = if (kind == TrackKind.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        tracks.groups.any { it.type == type && params.overrides.containsKey(it.mediaTrackGroup) }
    }.toSet()

    private fun choices(tracks: Tracks): List<TrackChoice> = buildList {
        tracks.groups.forEachIndexed { g, group ->
            val kind = when (group.type) {
                C.TRACK_TYPE_AUDIO -> TrackKind.AUDIO
                C.TRACK_TYPE_TEXT -> TrackKind.SUBTITLE
                else -> return@forEachIndexed
            }
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val format = group.getTrackFormat(i)
                val label = listOfNotNull(format.label?.takeIf { it.isNotBlank() },
                    format.language?.takeIf { it.isNotBlank() && it != "und" },
                    format.sampleMimeType?.substringAfter('/')).distinct().joinToString(" · ")
                    .ifBlank { "#"+ (i + 1) }
                add(TrackChoice(trackEpoch, g, i, kind, label, format.language, group.isTrackSelected(i),
                    TrackIdentity.from(format.language, format.label, format.sampleMimeType, format.channelCount, format.sampleRate, format.roleFlags)))
            }
        }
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
        val tracks = trackInfo(p)
        val duration = p.duration.takeIf { it > 0 && it != C.TIME_UNSET }
        val seekable = p.isCurrentMediaItemSeekable
        val video = p.videoFormat
        val audio = p.audioFormat
        val counters = p.videoDecoderCounters?.also { it.ensureUpdated() }
        if (previousCounters !== counters) { previousCounters = counters; renderRate.reset() }
        val now = SystemClock.elapsedRealtime()
        val received = receivedBytes?.get()
        val download = downloadRate.sample(now, received)
        val rendered = renderRate.sample(now, counters?.renderedOutputBufferCount?.toLong()
            ?.takeIf { phase == PlayPhase.PLAYING && surface != null })
        val output = configuredAudio?.get()
        mutable.value = PlaybackState(phase, kind, failure, p.currentPosition.coerceAtLeast(0),
            duration, seekable,
            size.width, size.height, size.pixelWidthHeightRatio,
            tracks = tracks.choices,
            audioPreference = audioPreference,
            subtitlePreference = subtitlePreference,
            manualTracks = tracks.manual,
            subtitlesDisabled = tracks.subtitlesDisabled,
            frameRate = video?.frameRate?.takeIf { it.isFinite() && it > 0 },
            audioCodec = audio?.sampleMimeType,
            videoCodec = video?.sampleMimeType,
            bufferedMs = p.totalBufferedDuration.coerceAtLeast(0),
            playbackExpected = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            videoBitrate = video?.bitrate?.takeIf { it > 0 },
            droppedFrames = counters?.droppedBufferCount?.coerceAtLeast(0),
            videoDecoder = videoDecoder, audioDecoder = audioDecoder,
            audioSampleRate = audio?.sampleRate?.takeIf { it > 0 },
            audioChannels = audio?.channelCount?.takeIf { it > 0 },
            speed = p.playbackParameters.speed,
            renderedFramesPerSecond = rendered,
            downloadBitsPerSecond = download?.times(8.0),
            downloadedBytes = received,
            estimatedBandwidthBitsPerSecond = estimatedBandwidth,
            dynamicWindow = p.isCurrentMediaItemDynamic,
            audioFailure = audioFailure,
            httpStatus = failureHttpStatus,
            serverDeferredRetry = serverDeferredRetry,
            configuredPcmChannels = output?.pcmChannels,
            configuredEncodedAudio = output?.encoded == true,
            canSetSpeed = PlaybackSpeedPolicy.supported(kind, seekable,
                duration, p.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)))
    }
    private fun disposePlayer() {
        val p = player
        player = null
        videoDecoder = null
        audioDecoder = null
        configuredAudio = null
        audioFailure = false
        receivedBytes = null
        estimatedBandwidth = null
        previousCounters = null
        downloadRate.reset()
        renderRate.reset()
        trackEpoch++
        trackSnapshot = null
        captionState.value = emptyList()
        p?.release()
    }
    override fun stop() {
        main(); disposePlayer(); failure = null; failureHttpStatus = null; serverDeferredRetry = false
        mutable.value = PlaybackState()
    }
    override fun release() { main(); if (!released) { stop(); surface = null; released = true } }
}
