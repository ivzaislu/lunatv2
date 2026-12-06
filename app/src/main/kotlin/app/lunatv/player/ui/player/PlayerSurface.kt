package app.lunatv.player.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.playback.*
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay

@Composable
internal fun PlayerSurface(session: PlaybackSession, sessionState: SessionState, prefs: PlaybackPreferences, onExit: () -> Unit) {
    val state = sessionState.playback
    val waiting = sessionState.waiting
    var visible by remember { mutableStateOf(prefs.osdOnStart) }
    var interaction by remember { mutableIntStateOf(0) }
    val screen = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    val terminal = sessionState.stage == ConnectionStage.FINISHED && (state.phase == PlayPhase.ERROR || state.phase == PlayPhase.ENDED)
    val showControls = visible || terminal || waiting
    fun show() { visible = true; interaction++ }
    fun back() { if (visible && !terminal && !waiting) visible = false else onExit() }
    fun toggle() {
        if (state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING) session.pause() else session.resume()
        show()
    }
    BackHandler { back() }
    LaunchedEffect(visible, interaction, state.phase, prefs.osdSeconds) {
        if (visible && state.phase == PlayPhase.PLAYING) {
            delay(prefs.osdSeconds * 1000L)
            visible = false
        }
    }
    LaunchedEffect(showControls, terminal, waiting) {
        val target = if (showControls) controls else screen
        runCatching { target.requestFocus() }
    }
    val captured = remember { mutableSetOf<Key>() }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp && captured.remove(event.key)) return@onPreviewKeyEvent true
        val key = when (event.key) {
            Key.DirectionCenter, Key.Enter -> RemoteKey.OK
            Key.DirectionLeft -> RemoteKey.LEFT
            Key.DirectionRight -> RemoteKey.RIGHT
            Key.DirectionUp -> RemoteKey.UP
            Key.DirectionDown -> RemoteKey.DOWN
            Key.MediaPlayPause -> RemoteKey.PLAY_PAUSE
            Key.MediaPlay -> RemoteKey.PLAY
            Key.MediaPause -> RemoteKey.PAUSE
            Key.MediaStop -> RemoteKey.STOP
            else -> RemoteKey.OTHER
        }
        if (event.key in captured) return@onPreviewKeyEvent true
        val action = RemotePolicy.action(key, showControls, state.seekable)
        if (action == RemoteAction.PASS) {
            if (showControls && event.type == KeyEventType.KeyDown) interaction++
            false
        } else {
            if (event.type == KeyEventType.KeyDown) {
                captured.add(event.key)
                when (action) {
                    RemoteAction.SHOW_OSD -> show()
                    RemoteAction.HIDE_OSD -> visible = false
                    RemoteAction.TOGGLE_PLAYBACK -> toggle()
                    RemoteAction.PLAY -> { session.resume(); show() }
                    RemoteAction.PAUSE -> { session.pause(); show() }
                    RemoteAction.STOP -> onExit()
                    RemoteAction.SEEK_BACK -> { session.seekTo(state.positionMs - 10000); show() }
                    RemoteAction.SEEK_FORWARD -> { session.seekTo(state.positionMs + 10000); show() }
                    RemoteAction.EXIT -> onExit()
                    RemoteAction.PASS -> Unit
                }
            }
            true
        }
    }.focusRequester(screen).focusable()) {
        VideoHost(session.engine, state, prefs.picture, Modifier.fillMaxSize())
        if (showControls || state.phase == PlayPhase.BUFFERING) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(C.Background.copy(alpha = prefs.osdOpacity / 100f)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val status = when (sessionState.stage) {
                    ConnectionStage.RESOLVING -> stringResource(R.string.play_connecting)
                    ConnectionStage.RETRY_WAIT -> stringResource(R.string.play_retrying, sessionState.attempt)
                    else -> stringResource(when (state.phase) {
                    PlayPhase.IDLE -> R.string.play_idle
                    PlayPhase.BUFFERING -> R.string.play_buffering
                    PlayPhase.PLAYING -> R.string.play_playing
                    PlayPhase.PAUSED -> R.string.play_paused
                    PlayPhase.ENDED -> R.string.play_ended
                    PlayPhase.ERROR -> R.string.play_error
                    })
                }
                Text(status + if (!waiting && state.width > 0) " · " + state.width + " × " + state.height else "", color = C.Text)
                if (terminal && state.phase == PlayPhase.ERROR) Text(stringResource(when (state.error) {
                    PlayError.AUTHENTICATION -> R.string.play_auth_error
                    PlayError.NETWORK -> R.string.play_network_error
                    PlayError.INVALID_STREAM -> R.string.play_invalid_error
                    PlayError.DECODER -> R.string.play_decoder_error
                    else -> R.string.play_error
                }), color = C.Secondary)
                if (!waiting && state.seekable) Text(formatTime(state.positionMs) + " / " + formatTime(state.durationMs ?: 0), color = C.Secondary)
                if (showControls) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!terminal && !waiting) {
                        TvButton(stringResource(if (state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING) R.string.test_pause else R.string.test_play),
                            { toggle() }, Modifier.focusRequester(controls))
                        if (state.seekable) {
                            TvButton("−10 s", { session.seekTo(state.positionMs - 10000); show() })
                            TvButton("+10 s", { session.seekTo(state.positionMs + 10000); show() })
                        }
                    }
                    if (terminal && state.phase == PlayPhase.ERROR) {
                        TvButton(stringResource(R.string.play_retry), { session.retryNow(); show() }, Modifier.focusRequester(controls))
                    }
                    TvButton(stringResource(R.string.test_stop), onExit,
                        if (waiting || (terminal && state.phase != PlayPhase.ERROR)) Modifier.focusRequester(controls) else Modifier)
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    return "%02d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60)
}
