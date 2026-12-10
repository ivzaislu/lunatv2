package app.lunatv.player.playback

import app.lunatv.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConnectionStage { RESOLVING, RETRY_WAIT, ACTIVE, FINISHED }

data class SessionState(
    val stage: ConnectionStage = ConnectionStage.FINISHED,
    val playback: PlaybackState = PlaybackState(),
    val attempt: Int = 0,
    val archiveOffsetMs: Long = 0L,
    val archiveServerSeek: Boolean = false,
    val archiveServerSeekStepMs: Long = 1000L,
) {
    val waiting: Boolean get() = stage == ConnectionStage.RESOLVING || stage == ConnectionStage.RETRY_WAIT
}

/** One main-thread owner per player. Stop invalidates the resolver before releasing its resources.
 * Automatic retries are bounded for the entire request, not reset by brief playback. */
class PlaybackSession(
    val engine: PlaybackEngine,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val resolveDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val mutable = MutableStateFlow(SessionState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var generation = 0L
    private var released = false
    private var backgroundSuspended = false
    private var launch: PlaybackLaunch? = null
    private var lastPosition: Long? = null
    private var archiveOffsetMs = 0L
    private var pendingArchiveResumeMs = 0L
    private var archiveServerSeek = false
    private var archiveServerSeekStepMs = 1000L
    private var quality: VideoQuality? = null
    private val rememberedTracks = mutableMapOf<TrackKind, TrackIdentity?>()
    private var requestedAudio = AudioLanguage.AUTO
    private var requestedSubtitles = SubtitleLanguage.OFF
    private var pendingAudio = false
    private var pendingSubtitles = false
    private var requestedSpeed = 1f
    private var recoveredAudioPreferences: PlaybackPreferences? = null
    private var watchdog: StreamWatchdog? = null
    // Keep references to the immutable track result, not a second track list.
    private var restoredChoices: List<TrackChoice>? = null
    private var restoredManual: Set<TrackKind>? = null
    private var restoredDisabled: Boolean? = null
    private fun invalidateTrackRestore() {
        restoredChoices = null
        restoredManual = null
        restoredDisabled = null
    }
    private fun PlayPhase.controllable() = this == PlayPhase.PLAYING ||
        this == PlayPhase.PAUSED || this == PlayPhase.BUFFERING

    fun start(launch: PlaybackLaunch) {
        check(!released)
        backgroundSuspended = false
        rememberedTracks.clear()
        recoveredAudioPreferences = null
        this.launch = launch
        lastPosition = null
        archiveOffsetMs = launch.archiveInitialOffsetMs
        pendingArchiveResumeMs = launch.archiveNativeResumeMs
        archiveServerSeek = false
        archiveServerSeekStepMs = 1000L
        quality = launch.preferences.quality
        requestedAudio = launch.preferences.audioLanguage
        requestedSubtitles = launch.preferences.subtitleLanguage
        pendingAudio = false; pendingSubtitles = false
        requestedSpeed = PlaybackSpeedPolicy.normalize(launch.preferences.vodSpeed)
        connect(launch)
    }

    private fun connect(launch: PlaybackLaunch) {
        job?.cancel()
        val ticket = ++generation
        invalidateTrackRestore()
        engine.stop()
        val request = launch.request
        val offset = archiveOffsetMs
        fun snapshot(stage: ConnectionStage, playback: PlaybackState, attempt: Int = 0) =
            SessionState(stage, playback, attempt, offset, archiveServerSeek, archiveServerSeekStepMs)
        mutable.value = snapshot(ConnectionStage.RESOLVING, PlaybackState(kind = request.kind))
        job = scope.launch {
            var attempts = 0
            // At most one access-refusal refresh per connection request, even
            // if a refreshed link briefly works. Shares the ordinary retry budget.
            var refreshedAccessFailure = false
            while (isActive && ticket == generation) {
                mutable.value = snapshot(ConnectionStage.RESOLVING, PlaybackState(kind = request.kind), attempts)
                var refreshableLink = false
                var allowAutomaticRetry = true
                val result = try {
                    val segmentResolver = launch.resolveArchiveSegment
                    val segment = if (segmentResolver != null) withContext(resolveDispatcher) { segmentResolver(offset) } else null
                    val stream = segment?.stream ?: withContext(resolveDispatcher) { request.resolve() }
                    refreshableLink = stream.refreshableLink
                    ensureActive()
                    if (ticket != generation) return@launch
                    archiveServerSeek = segment?.serverSeek == true
                    archiveServerSeekStepMs = segment?.serverSeekStepMs ?: 1000L
                    val resume = SessionPolicy.resumePosition(request.kind, lastPosition, request.startMs)
                    val archive = launch.archiveProgramme
                    if (archive != null && resume > 0L)
                        pendingArchiveResumeMs = resume.coerceIn(0L, ArchiveSeekPolicy.duration(archive) - offset)
                    val effective = recoveredAudioPreferences ?: launch.preferences
                    invalidateTrackRestore()
                    engine.play(stream, request.kind, effective.copy(quality = quality ?: launch.preferences.quality,
                        audioLanguage = requestedAudio, subtitleLanguage = requestedSubtitles),
                        if (archive != null) 0L else resume)
                    val monitor = StreamWatchdog(maxOf(30_000L, launch.preferences.buffer.maxMs.toLong() + 15_000L))
                    watchdog = monitor
                    var observed = engine.state.value
                    while (isActive && ticket == generation) {
                        engine.refreshState()
                        applyLanguages()
                        restoreTracks()
                        applySpeed()
                        var playback = engine.state.value
                        val pendingProgramme = launch.archiveProgramme
                        if (pendingArchiveResumeMs > 0L && pendingProgramme != null && playback.phase == PlayPhase.PLAYING) {
                            val limit = ArchiveSeekPolicy.segmentLimit(pendingProgramme, offset, playback.durationMs,
                                playback.seekable, playback.dynamicWindow)
                            val position = pendingArchiveResumeMs
                            pendingArchiveResumeMs = 0L
                            // Do not request a native offset before Media3 has reported its real timeline.
                            if (limit != null) {
                                engine.seekTo(position.coerceIn(0L, limit))
                                engine.refreshState()
                                playback = engine.state.value
                                monitor.reset()
                            }
                        }
                        if (playback.phase == PlayPhase.PLAYING || playback.phase == PlayPhase.PAUSED ||
                            (playback.seekable && playback.phase == PlayPhase.BUFFERING)) {
                            val programme = launch.archiveProgramme
                            if (programme != null) {
                                val limit = ArchiveSeekPolicy.segmentLimit(programme, offset, playback.durationMs, playback.seekable, playback.dynamicWindow)
                                if (limit != null && playback.phase != PlayPhase.BUFFERING)
                                    lastPosition = playback.positionMs.coerceIn(0L, limit)
                                else if (playback.dynamicWindow || (limit == null && playback.phase != PlayPhase.BUFFERING))
                                    lastPosition = null
                            } else if (request.kind != PlaybackKind.LIVE) lastPosition = playback.positionMs
                        }
                        val programme = launch.archiveProgramme
                        // A provider can return more than the requested programme.
                        // Only a fixed, known timeline is safe to use as an EPG clock.
                        if (programme != null && !playback.dynamicWindow &&
                            (playback.durationMs ?: 0L) > 0L &&
                            (playback.phase.controllable() || playback.phase == PlayPhase.ENDED) &&
                            playback.positionMs >= ArchiveSeekPolicy.duration(programme) - offset) {
                            observed = playback.copy(phase = PlayPhase.ENDED,
                                positionMs = ArchiveSeekPolicy.duration(programme) - offset,
                                playbackExpected = false)
                            break
                        }
                        observed = playback
                        if (monitor.expired(nowMs(), playback.playbackExpected,
                                playback.phase == PlayPhase.BUFFERING, playback.phase == PlayPhase.PLAYING, playback.positionMs)) {
                            observed = playback.copy(phase = PlayPhase.ERROR, error = PlayError.NETWORK)
                            break
                        }
                        mutable.value = snapshot(ConnectionStage.ACTIVE, playback, attempts)
                        if (playback.phase == PlayPhase.ERROR || playback.phase == PlayPhase.ENDED) break
                        delay(300)
                    }
                    observed
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ProviderException) {
                    allowAutomaticRetry = e.allowAutomaticRetry
                    // A resolver rejection is not a media-host refusal.
                    refreshableLink = false
                    PlaybackState(PlayPhase.ERROR, request.kind, when (e.reason) {
                        ProviderFailure.NETWORK, ProviderFailure.RATE_LIMIT -> PlayError.NETWORK
                        ProviderFailure.AUTHENTICATION -> PlayError.AUTHENTICATION
                        else -> PlayError.OTHER
                    })
                } catch (_: Exception) {
                    PlaybackState(PlayPhase.ERROR, request.kind, PlayError.OTHER)
                }
                ensureActive()
                if (ticket != generation) return@launch
                if (result.phase == PlayPhase.ERROR && result.error == PlayError.DECODER &&
                    result.audioFailure && recoveredAudioPreferences == null) {
                    val retry = AudioRecovery.next(launch.preferences)
                    if (retry != null) {
                        // Only one retry for this request, also across archive seeks and
                        // network reconnects. Re-resolve the locator; keep VOD position
                        // and requested tracks; do not persist the emergency settings.
                        recoveredAudioPreferences = retry
                        engine.stop()
                        mutable.value = snapshot(ConnectionStage.RESOLVING, result, attempts)
                        continue
                    }
                }
                val liveEnded = request.kind == PlaybackKind.LIVE && result.phase == PlayPhase.ENDED
                val accessRefresh = refreshableLink && !refreshedAccessFailure &&
                    result.phase == PlayPhase.ERROR && result.error == PlayError.AUTHENTICATION &&
                    result.httpStatus in setOf(401, 403)
                val temporary = allowAutomaticRetry && !result.serverDeferredRetry &&
                    (result.error == PlayError.NETWORK || accessRefresh)
                val delayMs = SessionPolicy.retryDelay(attempts, temporary, liveEnded)
                if (delayMs != null && accessRefresh) refreshedAccessFailure = true
                if (delayMs == null) {
                    engine.stop()
                    mutable.value = snapshot(ConnectionStage.FINISHED, if (liveEnded) result.copy(phase = PlayPhase.ERROR, error = PlayError.NETWORK) else result, attempts)
                    return@launch
                }
                attempts++
                engine.stop()
                mutable.value = snapshot(ConnectionStage.RETRY_WAIT, result, attempts)
                delay(delayMs)
            }
        }
    }

    /** Close the decoder and network in the background, retaining only the
     * existing LIVE request/selection intent in RAM. Re-resolve on foreground. */
    internal fun suspendLiveForBackground(): Boolean {
        if (released || launch?.request?.kind != PlaybackKind.LIVE) return false
        if (backgroundSuspended) return true
        if (mutable.value.stage == ConnectionStage.FINISHED) return false
        backgroundSuspended = true
        generation++
        job?.cancel()
        job = null
        watchdog = null
        invalidateTrackRestore()
        engine.stop()
        mutable.value = SessionState(ConnectionStage.RESOLVING, PlaybackState(kind = PlaybackKind.LIVE))
        return true
    }

    internal fun resumeLiveFromBackground() {
        if (released || !backgroundSuspended) return
        backgroundSuspended = false
        launch?.takeIf { it.request.kind == PlaybackKind.LIVE }?.let(::connect)
    }

    fun retryNow() { if (!released && !backgroundSuspended) launch?.let { connect(it) } }
    fun pause() { if (mutable.value.stage == ConnectionStage.ACTIVE) { watchdog?.reset(); engine.pause() } }
    fun resume() { if (mutable.value.stage == ConnectionStage.ACTIVE) engine.resume() }
    fun seekTo(ms: Long) {
        if (mutable.value.stage != ConnectionStage.ACTIVE) return
        val playback = engine.state.value
        val current = launch
        val programme = current?.archiveProgramme
        val target = if (current != null && programme != null) {
            val relative = ArchiveSeekPolicy.position(programme, ms)
            val limit = ArchiveSeekPolicy.segmentLimit(programme, archiveOffsetMs,
                playback.durationMs, playback.seekable, playback.dynamicWindow)
            val local = relative - archiveOffsetMs
            if (limit != null && local in 0L..limit) local
            else if (archiveServerSeek && current.resolveArchiveSegment != null) {
                val nextOffset = ArchiveSeekPolicy.serverTarget(programme, relative, archiveServerSeekStepMs)
                archiveOffsetMs = nextOffset
                pendingArchiveResumeMs = 0L
                lastPosition = null
                connect(current)
                return
            } else {
                if (limit == null) return
                local.coerceIn(0L, limit)
            }
        } else {
            if (!playback.seekable) return
            ms.coerceAtLeast(0).let { pos ->
                playback.durationMs?.takeIf { it > 0 }?.let { pos.coerceAtMost(it) } ?: pos
            }
        }
        watchdog?.reset()
        engine.seekTo(target)
        if (programme != null) pendingArchiveResumeMs = 0L
        else if (playback.kind != PlaybackKind.LIVE) lastPosition = target
        engine.refreshState()
        mutable.value = mutable.value.copy(playback = engine.state.value)
    }

    fun selectTrack(kind: TrackKind, choice: TrackChoice?): Boolean {
        if (mutable.value.stage != ConnectionStage.ACTIVE) return false
        if (choice != null && (choice.kind != kind || choice !in engine.state.value.tracks)) return false
        if (!engine.selectTrack(kind, choice)) return false
        invalidateTrackRestore()
        if (choice == null) {
            if (kind == TrackKind.AUDIO) rememberedTracks.remove(kind) else rememberedTracks[kind] = null
        } else {
            val identity = choice.identity
            if (identity == null || identity.uniqueChoice(kind, engine.state.value.tracks) == null) rememberedTracks.remove(kind)
            else rememberedTracks[kind] = identity
        }
        mutable.value = mutable.value.copy(playback = engine.state.value)
        return true
    }
    fun setAudioLanguage(value: AudioLanguage, resetManual: Boolean = false) {
        if (value == requestedAudio && !resetManual) return
        requestedAudio = value
        rememberedTracks.remove(TrackKind.AUDIO)
        invalidateTrackRestore()
        pendingAudio = true
        updateLanguages()
    }
    fun setSubtitleLanguage(value: SubtitleLanguage, resetManual: Boolean = false) {
        if (value == requestedSubtitles && !resetManual) return
        requestedSubtitles = value
        rememberedTracks.remove(TrackKind.SUBTITLE)
        invalidateTrackRestore()
        pendingSubtitles = true
        updateLanguages()
    }
    private fun updateLanguages() {
        if (mutable.value.stage == ConnectionStage.ACTIVE) {
            applyLanguages()
            mutable.value = mutable.value.copy(playback = engine.state.value)
        }
    }
    private fun applyLanguages() {
        val playback = engine.state.value
        if (!playback.phase.controllable()) return
        if ((pendingAudio || playback.audioPreference != requestedAudio) && engine.setAudioLanguage(requestedAudio)) pendingAudio = false
        if ((pendingSubtitles || playback.subtitlePreference != requestedSubtitles) && engine.setSubtitleLanguage(requestedSubtitles)) pendingSubtitles = false
    }
    private fun restoreTracks() {
        if (rememberedTracks.isEmpty()) return
        val initial = engine.state.value
        if (!initial.phase.controllable()) { invalidateTrackRestore(); return }
        if (restoredChoices === initial.tracks && restoredManual == initial.manualTracks &&
            restoredDisabled == initial.subtitlesDisabled) return
        var attempted = false
        for ((kind, identity) in rememberedTracks) {
            val playback = engine.state.value
            if (!playback.phase.controllable()) { attempted = true; continue }
            if (identity == null) {
                if (kind == TrackKind.SUBTITLE && !playback.subtitlesDisabled) {
                    attempted = true
                    engine.selectTrack(kind, null)
                }
            } else {
                val match = identity.uniqueChoice(kind, playback.tracks) ?: continue
                if (!match.selected || kind !in playback.manualTracks) {
                    attempted = true
                    engine.selectTrack(kind, match)
                }
            }
        }
        // Unavailable/ambiguous choices need no search until tracks change.
        // Failed or asynchronous commands still retry on the existing monitor.
        if (!attempted) {
            restoredChoices = initial.tracks
            restoredManual = initial.manualTracks
            restoredDisabled = initial.subtitlesDisabled
        } else invalidateTrackRestore()
    }
    private fun applySpeed() {
        val playback = engine.state.value
        if (!playback.phase.controllable()) return
        val supported = PlaybackSpeedPolicy.supported(playback.kind, playback.seekable, playback.durationMs, playback.canSetSpeed)
        val target = PlaybackSpeedPolicy.effective(requestedSpeed, supported)
        if (playback.speed != target) engine.setPlaybackSpeed(target)
    }
    fun setPlaybackSpeed(value: Float) {
        requestedSpeed = PlaybackSpeedPolicy.normalize(value)
        if (mutable.value.stage == ConnectionStage.ACTIVE) {
            watchdog?.reset()
            applySpeed()
            mutable.value = mutable.value.copy(playback = engine.state.value)
        }
    }
    fun setQuality(value: VideoQuality) {
        quality = value
        if (mutable.value.stage == ConnectionStage.ACTIVE) engine.setQuality(value)
    }

    fun stop() {
        backgroundSuspended = false
        generation++
        job?.cancel()
        job = null
        launch = null
        recoveredAudioPreferences = null
        rememberedTracks.clear()
        invalidateTrackRestore()
        lastPosition = null
        archiveOffsetMs = 0L
        pendingArchiveResumeMs = 0L
        archiveServerSeek = false
        archiveServerSeekStepMs = 1000L
        quality = null
        requestedSpeed = 1f
        requestedAudio = AudioLanguage.AUTO; requestedSubtitles = SubtitleLanguage.OFF
        pendingAudio = false; pendingSubtitles = false
        watchdog = null
        engine.stop()
        mutable.value = SessionState()
    }

    fun release() {
        if (released) return
        stop()
        released = true
        scope.cancel()
        engine.release()
    }
}
