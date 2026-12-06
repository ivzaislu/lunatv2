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
        var releases = 0
        override fun attach(surface: SurfaceView?) = Unit
        override fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long) {
            starts.add(startMs)
            state.value = PlaybackState(PlayPhase.PLAYING, kind, positionMs = startMs, seekable = kind != PlaybackKind.LIVE)
        }
        override fun pause() { state.value = state.value.copy(phase = PlayPhase.PAUSED) }
        override fun resume() { state.value = state.value.copy(phase = PlayPhase.PLAYING) }
        override fun seekTo(positionMs: Long) { state.value = state.value.copy(positionMs = positionMs) }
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
}
