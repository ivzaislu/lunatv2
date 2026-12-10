package app.lunatv.player.playback

import android.view.SurfaceView
import app.lunatv.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSessionTest {
    private class FakeEngine : PlaybackEngine {
        override val state = MutableStateFlow(PlaybackState())
        val starts = mutableListOf<Long>()
        val preferencesUsed = mutableListOf<PlaybackPreferences>()
        val speedChanges = mutableListOf<Float>()
        val trackSelections = mutableListOf<Pair<TrackKind, TrackChoice?>>()
        var tracksOnPlay: List<TrackChoice> = emptyList()
        var rejectSelection = false
        val languageChanges = mutableListOf<TrackKind>()
        var rejectLanguages = false
        var releases = 0
        override fun attach(surface: SurfaceView?) = Unit
        override fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long) {
            starts.add(startMs)
            preferencesUsed.add(preferences)
            state.value = PlaybackState(PlayPhase.PLAYING, kind, positionMs = startMs, seekable = kind != PlaybackKind.LIVE, playbackExpected = true,
                durationMs = if (kind == PlaybackKind.LIVE) null else 120000L,
                canSetSpeed = kind == PlaybackKind.VOD || kind == PlaybackKind.RECORDING,
                tracks = tracksOnPlay, audioPreference = preferences.audioLanguage,
                subtitlePreference = preferences.subtitleLanguage, subtitlesDisabled = preferences.subtitleLanguage == SubtitleLanguage.OFF)
        }
        override fun pause() { state.value = state.value.copy(phase = PlayPhase.PAUSED, playbackExpected = false) }
        override fun resume() { state.value = state.value.copy(phase = PlayPhase.PLAYING, playbackExpected = true) }
        override fun seekTo(positionMs: Long) { state.value = state.value.copy(positionMs = positionMs) }
        override fun setAudioLanguage(value: AudioLanguage): Boolean {
            if (rejectLanguages) return false
            languageChanges.add(TrackKind.AUDIO)
            state.value = state.value.copy(audioPreference = value, manualTracks = state.value.manualTracks - TrackKind.AUDIO)
            return true
        }
        override fun setSubtitleLanguage(value: SubtitleLanguage): Boolean {
            if (rejectLanguages) return false
            languageChanges.add(TrackKind.SUBTITLE)
            state.value = state.value.copy(subtitlePreference = value, subtitlesDisabled = value == SubtitleLanguage.OFF,
                manualTracks = state.value.manualTracks - TrackKind.SUBTITLE)
            return true
        }
        override fun setPlaybackSpeed(speed: Float) { speedChanges.add(speed); state.value = state.value.copy(speed = speed) }
        override fun selectTrack(kind: TrackKind, choice: TrackChoice?): Boolean {
            if (rejectSelection || (choice != null && choice !in state.value.tracks)) return false
            trackSelections.add(kind to choice)
            val manual = if (choice == null) state.value.manualTracks - kind else state.value.manualTracks + kind
            state.value = state.value.copy(
                manualTracks = manual,
                subtitlesDisabled = if (kind == TrackKind.SUBTITLE) choice == null else state.value.subtitlesDisabled,
                tracks = state.value.tracks.map { if (it.kind == kind) it.copy(selected = it == choice) else it }
            )
            return true
        }
        override fun refreshState() = Unit
        override fun stop() { state.value = PlaybackState() }
        override fun release() { releases++; stop() }
        fun fail(error: PlayError) { state.value = state.value.copy(phase = PlayPhase.ERROR, error = error) }
    }
    private fun launch(kind: PlaybackKind = PlaybackKind.VOD, start: Long = 0, onResolve: () -> Unit = {}) =
        PlaybackLaunch(PlaybackRequest(kind, start) {
            onResolve()
            PlayableStream("https://example.test/stream")
        }, PlaybackPreferences())

    @Test fun refreshableStreamRefusalRefreshesOnceAndResumesPosition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        var resolves = 0
        try {
            session.start(PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, 5_000L) {
                resolves++
                PlayableStream("https://example.test/stream?version=$resolves", refreshableLink = true)
            }, PlaybackPreferences()))
            runCurrent()
            engine.state.value = engine.state.value.copy(positionMs = 25_000L)
            advanceTimeBy(300); runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.AUTHENTICATION, httpStatus = 403)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.RETRY_WAIT, session.state.value.stage)
            advanceTimeBy(1000); runCurrent()
            assertEquals(listOf(5_000L, 25_000L), engine.starts)
            assertEquals(2, resolves)
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.AUTHENTICATION, httpStatus = 401)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, resolves)
        } finally { session.release() }
    }

    @Test fun providerRefusalAndDeferredRetryAreTerminalWithoutRefreshing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        var calls = 0
        try {
            for (reason in listOf(ProviderFailure.AUTHENTICATION, ProviderFailure.RATE_LIMIT, ProviderFailure.NETWORK)) {
                session.start(PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD) {
                    calls++
                    throw ProviderException(reason, allowAutomaticRetry = false)
                }, PlaybackPreferences()))
                runCurrent()
                assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
                advanceTimeBy(30_000); runCurrent()
            }
            assertEquals(3, calls)
            assertTrue(engine.starts.isEmpty())
        } finally { session.release() }
    }

    @Test fun streamRetryAfterOrNonRefreshableRefusalDoesNotReconnect() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        var calls = 0
        try {
            session.start(PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD) {
                calls++; PlayableStream("https://example.test/stream", refreshableLink = true)
            }, PlaybackPreferences()))
            runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.NETWORK,
                httpStatus = 429, serverDeferredRetry = true)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            session.start(launch { calls++ }); runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.AUTHENTICATION, httpStatus = 403)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, calls)
        } finally { session.release() }
    }

    @Test fun archiveRetryReopensSameSegmentAndRestoresOnlyAfterTimelineValidation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val row = PlaylistListing(PlaylistRef("source", "generation", 0, "channel"), "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 1_000L, 301_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        val offsets = mutableListOf<Long>()
        try {
            val archive = queue.archiveLaunch(0, programme, PlaybackPreferences(),
                segmentResolver = { _, _, offset ->
                    offsets.add(offset)
                    ResolvedArchiveSegment(PlayableStream("https://example.test/archive"), true)
                }, resumeMs = 150_000L, serverResume = true) { _, _ ->
                error("Segment resolver must be used")
            }!!
            session.start(archive)
            runCurrent()
            engine.state.value = engine.state.value.copy(positionMs = 30_000L)
            advanceTimeBy(300); runCurrent()
            // An unconfirmed seek/buffering position must not overwrite the checkpoint.
            engine.state.value = engine.state.value.copy(phase = PlayPhase.BUFFERING, positionMs = 80_000L)
            advanceTimeBy(300); runCurrent()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.RETRY_WAIT, session.state.value.stage)
            advanceTimeBy(1000); runCurrent()
            assertEquals(listOf(150_000L, 150_000L), offsets)
            assertEquals(listOf(0L, 0L), engine.starts)
            assertEquals(150_000L, session.state.value.archiveOffsetMs)
            assertEquals(30_000L, engine.state.value.positionMs)
            engine.fail(PlayError.AUTHENTICATION)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, offsets.size)
        } finally { session.release() }
    }

    @Test fun archiveHistoryResumeUsesServerOffsetOrVerifiedNativeSeek() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val row = PlaylistListing(PlaylistRef("source", "generation", 0, "channel"), "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 1_000L, 301_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        val offsets = mutableListOf<Long>()
        try {
            val server = queue.archiveLaunch(0, programme, PlaybackPreferences(),
                segmentResolver = { _, _, offset ->
                    offsets.add(offset)
                    ResolvedArchiveSegment(PlayableStream("https://example.test/archive"), true)
                }, resumeMs = 150_500L, serverResume = true) { _, _ ->
                error("Segment resolver must be used")
            }!!
            session.start(server)
            runCurrent()
            assertEquals(listOf(150_000L), offsets)
            assertEquals(150_000L, session.state.value.archiveOffsetMs)
            assertEquals(0L, engine.state.value.positionMs)
            val native = queue.archiveLaunch(0, programme, PlaybackPreferences(), resumeMs = 30_000L) { _, _ ->
                PlayableStream("https://example.test/archive")
            }!!
            session.start(native)
            runCurrent()
            assertEquals(0L, session.state.value.archiveOffsetMs)
            assertEquals(30_000L, engine.state.value.positionMs)
            assertEquals(listOf(0L, 0L), engine.starts)
        } finally { session.release() }
    }

    @Test fun minuteServerSeekAndResumeUseTheSameProgrammeOffset() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val row = PlaylistListing(PlaylistRef("source", "generation", 0, "channel"), "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 60_000L, 660_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        val offsets = mutableListOf<Long>()
        try {
            val archive = queue.archiveLaunch(0, programme, PlaybackPreferences(),
                segmentResolver = { _, _, offset ->
                    offsets.add(offset)
                    ResolvedArchiveSegment(PlayableStream("https://example.test/archive"), true, 60_000L)
                }, resumeMs = 155_000L, serverResume = true, serverSeekStepMs = 60_000L) { _, _ ->
                error("Segment resolver must be used")
            }!!
            session.start(archive)
            runCurrent()
            assertEquals(listOf(120_000L), offsets)
            assertEquals(120_000L, session.state.value.archiveOffsetMs)
            assertEquals(60_000L, session.state.value.archiveServerSeekStepMs)
            session.seekTo(135_000L)
            assertEquals(15_000L, engine.state.value.positionMs)
            session.seekTo(350_000L)
            runCurrent()
            assertEquals(listOf(120_000L, 300_000L), offsets)
            assertEquals(300_000L, session.state.value.archiveOffsetMs)
            assertEquals(0L, engine.state.value.positionMs)
        } finally { session.release() }
    }

    @Test fun serverSeekReopensOnlyWhenNativeSeekCannotReachProgrammePosition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val row = PlaylistListing(PlaylistRef("source", "generation", 0, "channel"), "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 1_000L, 301_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        val offsets = mutableListOf<Long>()
        try {
            val archive = queue.archiveLaunch(0, programme, PlaybackPreferences(),
                segmentResolver = { _, _, offset ->
                    offsets.add(offset)
                    ResolvedArchiveSegment(PlayableStream("https://example.test/archive"), true)
                }) { _, _ -> error("Segment resolver must be used") }!!
            session.start(archive)
            runCurrent()
            assertTrue(session.state.value.archiveServerSeek)
            session.seekTo(30_000L)
            assertEquals(30_000L, engine.state.value.positionMs)
            assertEquals(listOf(0L), offsets)
            engine.state.value = engine.state.value.copy(seekable = false)
            session.seekTo(150_500L)
            runCurrent()
            assertEquals(listOf(0L, 150_000L), offsets)
            assertEquals(150_000L, session.state.value.archiveOffsetMs)
            assertEquals(0L, engine.state.value.positionMs)
            session.seekTo(170_000L)
            assertEquals(20_000L, engine.state.value.positionMs)
            session.seekTo(60_000L)
            runCurrent()
            assertEquals(listOf(0L, 150_000L, 60_000L), offsets)
            assertEquals(listOf(0L, 0L, 0L), engine.starts)
            assertEquals(60_000L, session.state.value.archiveOffsetMs)
            session.stop()
            assertFalse(session.state.value.archiveServerSeek)
            assertEquals(0L, session.state.value.archiveOffsetMs)
        } finally { session.release() }
    }

    @Test fun fixedArchiveEndsAtOriginalProgrammeBoundaryButMovingWindowDoesNot() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val row = PlaylistListing(PlaylistRef("source", "generation", 0, "channel"), "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 1_000L, 61_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        val archive = queue.archiveLaunch(0, programme, PlaybackPreferences()) { _, _ ->
            PlayableStream("https://example.test/archive")
        }!!
        try {
            session.start(archive)
            runCurrent()
            engine.state.value = engine.state.value.copy(positionMs = 61_000L, dynamicWindow = true)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.ACTIVE, session.state.value.stage)
            engine.state.value = engine.state.value.copy(dynamicWindow = false)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            assertEquals(PlayPhase.ENDED, session.state.value.playback.phase)
            assertEquals(60_000L, session.state.value.playback.positionMs)
            assertFalse(session.state.value.playback.playbackExpected)
        } finally { session.release() }
    }

    @Test fun archiveNativeSeekClampsToProgrammeAndRejectsMovingWindows() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val ref = PlaylistRef("source", "generation", 0, "channel")
        val row = PlaylistListing(ref, "Channel", null, "group")
        val programme = GuideProgramme(GuideChannelKey.live(row), "past", 1_000L, 61_000L, "Past")
        val queue = LiveZap(listOf(row), "Source", { PlayableStream("https://example.test/live") })
        try {
            val archive = queue.archiveLaunch(0, programme, PlaybackPreferences()) { _, _ ->
                PlayableStream("https://example.test/archive")
            }!!
            session.start(archive)
            runCurrent()
            assertEquals(PlaybackKind.ARCHIVE, session.state.value.playback.kind)
            session.seekTo(100_000L)
            assertEquals(60_000L, engine.state.value.positionMs)
            engine.state.value = engine.state.value.copy(durationMs = 30_000L)
            session.seekTo(50_000L)
            assertEquals(30_000L, engine.state.value.positionMs)
            engine.state.value = engine.state.value.copy(dynamicWindow = true)
            session.seekTo(0L)
            assertEquals(30_000L, engine.state.value.positionMs)
        } finally { session.release() }
    }

    @Test fun reconnectResolvesAgainAndKeepsLastObservedPosition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        var resolves = 0
        try {
            session.start(launch(start = 10000) { resolves++ })
            runCurrent()
            assertEquals(listOf(10000L), engine.starts)
            engine.seekTo(5000)
            advanceTimeBy(300); runCurrent()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.RETRY_WAIT, session.state.value.stage)
            advanceTimeBy(1000); runCurrent()
            assertEquals(2, resolves)
            assertEquals(listOf(10000L, 5000L), engine.starts)
        } finally { session.release() }
    }

    @Test fun authFailureNeverAutoRetries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(launch())
            runCurrent()
            engine.fail(PlayError.AUTHENTICATION)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            assertEquals(PlayError.AUTHENTICATION, session.state.value.playback.error)
            advanceTimeBy(30000); runCurrent()
            assertEquals(1, engine.starts.size)
        } finally { session.release() }
    }

    @Test fun stopCancelsRetryAndReleaseIsIdempotent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(launch(PlaybackKind.LIVE))
            runCurrent()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.RETRY_WAIT, session.state.value.stage)
            session.stop()
            advanceTimeBy(30000); runCurrent()
            assertEquals(1, engine.starts.size)
            assertEquals(PlayPhase.IDLE, session.state.value.playback.phase)
        } finally { session.release(); session.release() }
        assertEquals(1, engine.releases)
    }

    @Test fun newerRequestInvalidatesSuspendedResolver() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, 1000) {
                kotlinx.coroutines.delay(10000)
                PlayableStream("https://example.test/old")
            }, PlaybackPreferences()))
            runCurrent()
            session.start(launch(start = 2000))
            runCurrent()
            advanceTimeBy(11000); runCurrent()
            assertEquals(listOf(2000L), engine.starts)
        } finally { session.release() }
    }

    @Test fun watchdogUsesFreshResolveResumeAndBoundedBudget() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher, { testScheduler.currentTime })
        var resolves = 0
        try {
            session.start(launch(start = 7000) { resolves++ })
            runCurrent()
            advanceTimeBy(16_000); runCurrent()
            assertEquals(2, resolves)
            assertEquals(listOf(7000L, 7000L), engine.starts)
            advanceTimeBy(200_000); runCurrent()
            assertEquals(6, resolves) // initial connection + five retries, never reset by brief PLAYING
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            assertEquals(PlayError.NETWORK, session.state.value.playback.error)
        } finally { session.release() }
    }

    @Test fun watchdogIgnoresPauseAndStopCancelsRecovery() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher, { testScheduler.currentTime })
        try {
            session.start(launch(PlaybackKind.LIVE)); runCurrent()
            session.pause()
            advanceTimeBy(100_000); runCurrent()
            assertEquals(1, engine.starts.size)
            session.resume()
            advanceTimeBy(16_000); runCurrent()
            session.stop()
            val count = engine.starts.size
            advanceTimeBy(100_000); runCurrent()
            assertEquals(count, engine.starts.size)
        } finally { session.release() }
    }

    @Test fun reconnectRetainsAudioOutputPreference() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(PlaybackLaunch(launch().request, PlaybackPreferences(audioOutput = AudioOutput.PCM)))
            runCurrent()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            assertEquals(2, engine.preferencesUsed.size)
            assertTrue(engine.preferencesUsed.all { it.audioOutput == AudioOutput.PCM })
            assertEquals(AudioOutput.AUTO, PlaybackPreferences().audioOutput)
            assertFalse(PlaybackPreferences().autoFrameRate)
        } finally { session.release() }
    }

    @Test fun seekCapabilityWorksForEveryPlaybackKindIncludingChannelArchiveAndRecording() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            for (kind in PlaybackKind.entries) {
                session.start(launch(kind)); runCurrent()
                // The resolver/engine must supply real capability and duration. Kind alone never grants seek.
                engine.state.value = engine.state.value.copy(seekable = true, durationMs = 120_000L)
                session.seekTo(45_000L)
                assertEquals(kind, session.state.value.playback.kind)
                assertEquals(45_000L, session.state.value.playback.positionMs)
                engine.state.value = engine.state.value.copy(seekable = false)
                session.seekTo(60_000L)
                assertEquals(45_000L, engine.state.value.positionMs)
            }
        } finally { session.release() }
    }

    @Test fun speedSurvivesPauseAndReconnectButNewLiveSessionStaysNormal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(PlaybackLaunch(launch().request, PlaybackPreferences(vodSpeed = 1.5f)))
            runCurrent()
            assertEquals(1.5f, session.state.value.playback.speed, 0f)
            session.pause()
            session.setPlaybackSpeed(2f)
            assertEquals(PlayPhase.PAUSED, session.state.value.playback.phase)
            assertEquals(2f, session.state.value.playback.speed, 0f)
            session.resume()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            assertEquals(2, engine.starts.size)
            assertEquals(2f, session.state.value.playback.speed, 0f)
            session.start(PlaybackLaunch(launch(PlaybackKind.LIVE).request, PlaybackPreferences(vodSpeed = 2f)))
            runCurrent()
            session.setPlaybackSpeed(2f)
            assertEquals(1f, session.state.value.playback.speed, 0f)
        } finally { session.release() }
    }

    @Test fun speedWaitsForCapabilitiesAndRejectsUnsupportedKinds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(launch()); runCurrent()
            engine.state.value = engine.state.value.copy(canSetSpeed = false)
            session.setPlaybackSpeed(1.25f)
            assertEquals(1f, engine.state.value.speed, 0f)
            engine.state.value = engine.state.value.copy(canSetSpeed = true)
            advanceTimeBy(300); runCurrent()
            assertEquals(1.25f, session.state.value.playback.speed, 0f)
            session.setPlaybackSpeed(Float.NaN)
            assertEquals(1f, session.state.value.playback.speed, 0f)
            for (kind in listOf(PlaybackKind.ARCHIVE, PlaybackKind.TIMESHIFT, PlaybackKind.LIVE)) {
                session.start(launch(kind)); runCurrent()
                engine.state.value = engine.state.value.copy(canSetSpeed = true, seekable = true, durationMs = 60000L)
                session.setPlaybackSpeed(2f)
                assertEquals(1f, session.state.value.playback.speed, 0f)
            }
        } finally { session.release() }
    }

    @Test fun unchangedManualTrackSnapshotIsNotScannedOnEveryMonitorTick() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val identity = TrackIdentity.from("ru", "Main", "audio/ac3", 6, 48000, 0)
        val choice = TrackChoice(1, 0, 0, TrackKind.AUDIO, "RU", "ru", false, identity)
        try {
            engine.tracksOnPlay = listOf(choice)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, choice))
            val selected = engine.state.value.tracks.single().copy(label = "Updated label")
            var reads = 0
            val stable = object : AbstractList<TrackChoice>() {
                override val size = 1
                override fun get(index: Int): TrackChoice {
                    require(index == 0)
                    reads++
                    return selected
                }
            }
            engine.state.value = engine.state.value.copy(tracks = stable)
            advanceTimeBy(300); runCurrent()
            val baseline = reads
            repeat(5) {
                engine.state.value = engine.state.value.copy(positionMs = (it + 1) * 300L)
                advanceTimeBy(300); runCurrent()
            }
            assertEquals(baseline, reads)
            val selections = engine.trackSelections.size
            engine.state.value = engine.state.value.copy(manualTracks = emptySet())
            advanceTimeBy(300); runCurrent()
            assertEquals(selections + 1, engine.trackSelections.size)
        } finally { session.release() }
    }

    @Test fun hiddenOsdProjectionIgnoresMovingCountersButPreservesPlaybackCapabilities() {
        val initial = SessionState(ConnectionStage.ACTIVE, PlaybackState(
            phase = PlayPhase.PLAYING, kind = PlaybackKind.ARCHIVE,
            durationMs = 120000L, seekable = true, width = 1920, height = 1080,
            playbackExpected = true, positionMs = 3000L, bufferedMs = 5000L,
            renderedFramesPerSecond = 25.0, downloadedBytes = 100L),
            archiveOffsetMs = 60000L, archiveServerSeek = true)
        val moved = initial.copy(playback = initial.playback.copy(
            positionMs = 6000L, bufferedMs = 4000L, downloadedBytes = 200L,
            droppedFrames = 2, downloadBitsPerSecond = 1200.0, renderedFramesPerSecond = 24.9))
        assertEquals(initial.withoutMotion(), moved.withoutMotion())
        assertNotEquals(initial.withoutMotion(), moved.copy(playback = moved.playback.copy(phase = PlayPhase.BUFFERING)).withoutMotion())
        assertNotEquals(initial.withoutMotion(), moved.copy(playback = moved.playback.copy(seekable = false)).withoutMotion())
        assertNotEquals(initial.withoutMotion(), moved.copy(archiveOffsetMs = 90000L).withoutMotion())
        assertEquals(6000L, moved.playback.positionMs)
    }

    @Test fun trackChoiceRestoresAfterReconnectWithReorderedTracksAndNewEpoch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val identity = TrackIdentity.from("ru", "Main", "audio/ac3", 6, 48000, 0)
        val original = TrackChoice(1, 0, 0, TrackKind.AUDIO, "RU", "ru", false, identity)
        try {
            engine.tracksOnPlay = listOf(original)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, original))
            val restored = original.copy(epoch = 99, group = 2, index = 3)
            engine.tracksOnPlay = listOf(original.copy(epoch = 99, identity = identity.copy(language = "de")), restored)
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            assertEquals(restored, engine.trackSelections.last().second)
            val count = engine.trackSelections.size
            advanceTimeBy(1200); runCurrent()
            assertEquals(count, engine.trackSelections.size) // no override loop
            assertFalse(session.selectTrack(TrackKind.AUDIO, original)) // stale picker
            session.start(launch()); runCurrent()
            advanceTimeBy(600); runCurrent()
            assertEquals(count, engine.trackSelections.size) // another video does not inherit manual choice
        } finally { session.release() }
    }

    @Test fun subtitleOffSurvivesReconnectAndAudioAutoClearsManualIntent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val identity = TrackIdentity.from("ru", null, "audio/aac", 2, 48000, 0)
        val track = TrackChoice(1, 0, 0, TrackKind.AUDIO, "RU", "ru", false, identity)
        try {
            engine.tracksOnPlay = listOf(track)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, track))
            assertTrue(session.selectTrack(TrackKind.AUDIO, null))
            assertTrue(session.selectTrack(TrackKind.SUBTITLE, null))
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            val count = engine.trackSelections.size
            engine.state.value = engine.state.value.copy(subtitlesDisabled = false)
            advanceTimeBy(300); runCurrent()
            assertEquals(count + 1, engine.trackSelections.size)
            assertEquals(TrackKind.SUBTITLE to null, engine.trackSelections.last())
            assertTrue(engine.state.value.subtitlesDisabled)
            assertTrue(TrackKind.AUDIO !in engine.state.value.manualTracks)
        } finally { session.release() }
    }

    @Test fun rejectedChoiceDoesNotReplaceRememberedTrackAndLateTracksCanRestore() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val identity = TrackIdentity.from("en", "Main", "audio/aac", 2, 48000, 0)
        val first = TrackChoice(1, 0, 0, TrackKind.AUDIO, "EN", "en", false, identity)
        val second = first.copy(index = 1, identity = identity.copy(language = "de"))
        try {
            engine.tracksOnPlay = listOf(first, second)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, first))
            engine.rejectSelection = true
            val currentSecond = engine.state.value.tracks.first { it.index == 1 }
            assertFalse(session.selectTrack(TrackKind.AUDIO, currentSecond))
            engine.rejectSelection = false
            engine.tracksOnPlay = emptyList()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            val count = engine.trackSelections.size
            engine.state.value = engine.state.value.copy(tracks = listOf(first.copy(epoch = 2), first.copy(epoch = 2, index = 2)))
            advanceTimeBy(300); runCurrent()
            assertEquals(count, engine.trackSelections.size) // ambiguous: no guess
            engine.state.value = engine.state.value.copy(tracks = listOf(second.copy(epoch = 3), first.copy(epoch = 3, index = 7)))
            advanceTimeBy(300); runCurrent()
            assertEquals(identity, engine.trackSelections.last().second?.identity)
            assertEquals(7, engine.trackSelections.last().second?.index)
        } finally { session.release() }
    }

    @Test fun originallyAmbiguousTrackIsNotRememberedEvenIfOnlyOneRemainsLater() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val identity = TrackIdentity.from(null, null, "audio/aac", 2, 48000, 0)
        val one = TrackChoice(1, 0, 0, TrackKind.AUDIO, "#1", null, false, identity)
        val two = one.copy(index = 1, label = "#2")
        try {
            engine.tracksOnPlay = listOf(one, two)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, one))
            val count = engine.trackSelections.size
            engine.tracksOnPlay = listOf(two.copy(epoch = 2))
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1600); runCurrent()
            assertEquals(count, engine.trackSelections.size)
        } finally { session.release() }
    }

    @Test fun languageChangesPreserveOtherManualTrackAndReconnectUsesCurrentPreferences() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val audio = TrackChoice(1, 0, 0, TrackKind.AUDIO, "RU", "ru", false, TrackIdentity.from("ru", "Main", "audio/aac", 2, 48000, 0))
        val subtitle = TrackChoice(1, 1, 0, TrackKind.SUBTITLE, "EN", "en", false, TrackIdentity.from("en", "Text", "text/vtt", -1, -1, 0))
        try {
            engine.tracksOnPlay = listOf(audio, subtitle)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, audio))
            assertTrue(session.selectTrack(TrackKind.SUBTITLE, subtitle))
            session.setAudioLanguage(AudioLanguage.GERMAN)
            assertFalse(TrackKind.AUDIO in engine.state.value.manualTracks)
            assertTrue(TrackKind.SUBTITLE in engine.state.value.manualTracks)
            session.pause()
            session.setAudioLanguage(AudioLanguage.AUTO)
            assertEquals(AudioLanguage.AUTO, session.state.value.playback.audioPreference)
            assertEquals(PlayPhase.PAUSED, session.state.value.playback.phase)
            session.resume()
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            assertEquals(AudioLanguage.AUTO, engine.preferencesUsed.last().audioLanguage)
            assertTrue(TrackKind.SUBTITLE in engine.state.value.manualTracks)
            assertFalse(TrackKind.AUDIO in engine.state.value.manualTracks)
            session.setSubtitleLanguage(SubtitleLanguage.GERMAN)
            assertFalse(TrackKind.SUBTITLE in engine.state.value.manualTracks)
            session.setSubtitleLanguage(SubtitleLanguage.OFF)
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(2300); runCurrent()
            assertEquals(SubtitleLanguage.OFF, engine.preferencesUsed.last().subtitleLanguage)
            assertTrue(engine.state.value.subtitlesDisabled)
        } finally { session.release() }
    }

    @Test fun unchangedLanguageDoesNotClearManualButExplicitSameLanguageDoes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val audio = TrackChoice(1, 0, 0, TrackKind.AUDIO, "RU", "ru", false, TrackIdentity.from("ru", "Main", "audio/aac", 2, 48000, 0))
        try {
            engine.tracksOnPlay = listOf(audio)
            session.start(launch()); runCurrent()
            assertTrue(session.selectTrack(TrackKind.AUDIO, audio))
            session.setAudioLanguage(AudioLanguage.AUTO)
            advanceTimeBy(300); runCurrent()
            assertTrue(TrackKind.AUDIO in engine.state.value.manualTracks)
            assertTrue(engine.languageChanges.isEmpty())
            session.setAudioLanguage(AudioLanguage.AUTO, resetManual = true)
            assertFalse(TrackKind.AUDIO in engine.state.value.manualTracks)
            assertEquals(listOf(TrackKind.AUDIO), engine.languageChanges)
            val count = engine.trackSelections.size
            engine.fail(PlayError.NETWORK)
            advanceTimeBy(1300); runCurrent()
            assertEquals(count, engine.trackSelections.size)
        } finally { session.release() }
    }

    @Test fun languageSetDuringResolveOrTemporaryRejectionEventuallyApplies() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(launch())
            session.setAudioLanguage(AudioLanguage.ENGLISH)
            session.setSubtitleLanguage(SubtitleLanguage.GERMAN)
            runCurrent()
            assertEquals(AudioLanguage.ENGLISH, engine.preferencesUsed.last().audioLanguage)
            assertEquals(SubtitleLanguage.GERMAN, engine.preferencesUsed.last().subtitleLanguage)
            engine.rejectLanguages = true
            session.setSubtitleLanguage(SubtitleLanguage.OFF)
            assertFalse(engine.state.value.subtitlesDisabled)
            engine.rejectLanguages = false
            advanceTimeBy(300); runCurrent()
            assertTrue(session.state.value.playback.subtitlesDisabled)
            session.setSubtitleLanguage(SubtitleLanguage.AUTO)
            assertFalse(session.state.value.playback.subtitlesDisabled)
            session.start(launch()); runCurrent()
            assertEquals(AudioLanguage.AUTO, engine.preferencesUsed.last().audioLanguage)
            assertEquals(SubtitleLanguage.OFF, engine.preferencesUsed.last().subtitleLanguage)
        } finally { session.release() }
    }

    @Test fun seekUsesActualWindowAndRejectsUnsupportedStream() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        try {
            session.start(launch())
            runCurrent()
            engine.state.value = engine.state.value.copy(durationMs = 60000L)
            session.seekTo(90000L)
            assertEquals(60000L, session.state.value.playback.positionMs)
            session.seekTo(-1000L)
            assertEquals(0L, session.state.value.playback.positionMs)
            engine.state.value = engine.state.value.copy(seekable = false)
            session.seekTo(30000L)
            assertEquals(0L, engine.state.value.positionMs)
        } finally { session.release() }
    }
    @Test fun audioFailureRetriesOnceWithFfmpegAndStereoAndKeepsPosition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeEngine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        var resolves = 0
        try {
            session.start(launch(start = 10_000) { resolves++ })
            runCurrent()
            engine.state.value = engine.state.value.copy(positionMs = 22_000)
            advanceTimeBy(300); runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.DECODER,
                audioFailure = true)
            advanceTimeBy(300); runCurrent()
            assertEquals(2, resolves)
            assertEquals(listOf(10_000L, 22_000L), engine.starts)
            assertEquals(AudioDecoder.AUTO, engine.preferencesUsed.first().audioDecoder)
            assertEquals(AudioDecoder.SOFTWARE, engine.preferencesUsed.last().audioDecoder)
            assertEquals(AudioOutput.STEREO, engine.preferencesUsed.last().audioOutput)
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ERROR, error = PlayError.DECODER,
                audioFailure = true)
            advanceTimeBy(300); runCurrent()
            assertEquals(ConnectionStage.FINISHED, session.state.value.stage)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, resolves)
        } finally { session.release() }
    }

    @Test fun audioRecoveryDoesNotOverrideExplicitSystemDecoderOrDisabledFallback() {
        assertNull(AudioRecovery.next(PlaybackPreferences(audioDecoder = AudioDecoder.SYSTEM)))
        assertNull(AudioRecovery.next(PlaybackPreferences(decoderFallback = false)))
        assertEquals(AudioOutput.PCM, AudioRecovery.next(PlaybackPreferences(audioOutput = AudioOutput.PCM))!!.audioOutput)
    }

}
