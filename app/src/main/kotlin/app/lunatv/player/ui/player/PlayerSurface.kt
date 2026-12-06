package app.lunatv.player.ui.player

import android.view.KeyEvent as NativeKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.playback.*
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay

private enum class Overlay { NONE, INFO, OPTIONS }

@Composable
internal fun PlayerSurface(session: PlaybackSession, sessionState: SessionState, prefs: PlaybackPreferences, onExit: () -> Unit) {
    val state = sessionState.playback
    val waiting = sessionState.waiting
    val terminal = sessionState.stage == ConnectionStage.FINISHED && (state.phase == PlayPhase.ERROR || state.phase == PlayPhase.ENDED)
    var overlay by remember { mutableStateOf(if (prefs.osdOnStart) Overlay.INFO else Overlay.NONE) }
    var interaction by remember { mutableIntStateOf(0) }
    var picture by remember(prefs.picture) { mutableStateOf(prefs.picture) }
    var stats by remember { mutableStateOf(false) }
    val screen = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    val options = overlay == Overlay.OPTIONS
    val showControls = options || terminal
    fun show(mode: Overlay) { overlay = mode; interaction++ }
    fun back() {
        if (overlay != Overlay.NONE && !terminal && !waiting) overlay = Overlay.NONE else onExit()
    }
    fun toggle() {
        if (state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING) session.pause() else session.resume()
        interaction++
    }
    BackHandler { back() }
    LaunchedEffect(overlay, interaction, state.phase, prefs.osdSeconds) {
        if (overlay != Overlay.NONE && state.phase == PlayPhase.PLAYING) {
            delay(prefs.osdSeconds * 1000L)
            overlay = Overlay.NONE
        }
    }
    LaunchedEffect(showControls, terminal, waiting) {
        val target = if (showControls && !waiting) controls else screen
        runCatching { target.requestFocus() }
    }
    val captured = remember { mutableSetOf<Key>() }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp && captured.remove(event.key)) return@onPreviewKeyEvent true
        if (event.key in captured) return@onPreviewKeyEvent true
        val code = event.nativeKeyEvent.keyCode
        val action: (() -> Unit)? = when {
            code == NativeKey.KEYCODE_INFO && !terminal -> ({ show(Overlay.INFO) })
            (code == NativeKey.KEYCODE_MENU || code == NativeKey.KEYCODE_SETTINGS) && !terminal && !waiting -> ({ show(Overlay.OPTIONS) })
            code == NativeKey.KEYCODE_MEDIA_STOP -> onExit
            terminal || waiting -> null
            event.key == Key.MediaPlayPause -> ({ toggle(); if (!options) show(Overlay.INFO) })
            event.key == Key.MediaPlay -> ({ session.resume(); if (!options) show(Overlay.INFO) })
            event.key == Key.MediaPause -> ({ session.pause(); if (!options) show(Overlay.INFO) })
            options -> null
            event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.DirectionDown -> ({ show(Overlay.OPTIONS) })
            event.key == Key.DirectionUp -> ({ show(Overlay.INFO) })
            event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> ({
                if (state.seekable) session.seekTo(state.positionMs + if (event.key == Key.DirectionRight) 10000 else -10000)
                show(Overlay.INFO)
            })
            else -> null
        }
        if (action == null) {
            if (options && event.type == KeyEventType.KeyDown) interaction++
            false
        } else {
            if (event.type == KeyEventType.KeyDown) { captured.add(event.key); action() }
            true
        }
    }.focusRequester(screen).focusable()) {
        VideoHost(session.engine, state, picture, Modifier.fillMaxSize())
        if (!waiting && !terminal && overlay != Overlay.NONE) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = prefs.osdOpacity / 100f)))
                .padding(start = 32.dp, end = 32.dp, top = 56.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OsdInfo(state)
                OsdProgress(state)
                if (options) {
                    val playing = state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING
                    val transportLabel = stringResource(if (playing) R.string.test_pause else R.string.test_play)
                    val pictureTitle = stringResource(R.string.picture_mode)
                    val pictureLabel = stringResource(when (picture) {
                        PictureMode.FIT -> R.string.picture_fit
                        PictureMode.FILL -> R.string.picture_fill
                        PictureMode.ZOOM -> R.string.picture_zoom
                    })
                    val stopLabel = stringResource(R.string.test_stop)
                    val items = buildList {
                        add(OsdItem("transport", transportLabel, null, if (playing) OsdIcon.PAUSE else OsdIcon.PLAY) { toggle() })
                        if (state.seekable) {
                            add(OsdItem("backward", "−10 s", null, OsdIcon.BACKWARD) { session.seekTo(state.positionMs - 10000); interaction++ })
                            add(OsdItem("forward", "+10 s", null, OsdIcon.FORWARD) { session.seekTo(state.positionMs + 10000); interaction++ })
                        }
                        add(OsdItem("picture", pictureTitle, pictureLabel, OsdIcon.PICTURE) {
                            picture = PictureMode.entries[(picture.ordinal + 1) % PictureMode.entries.size]; interaction++
                        })
                        add(OsdItem("stop", stopLabel, null, OsdIcon.STOP, onExit))
                    }
                    OsdCards(items, controls)
                }
            }
        }
        if (waiting || (!terminal && state.phase == PlayPhase.BUFFERING)) {
            val message = when (sessionState.stage) {
                ConnectionStage.RESOLVING -> stringResource(R.string.play_connecting)
                ConnectionStage.RETRY_WAIT -> stringResource(R.string.play_retrying, sessionState.attempt)
                else -> stringResource(R.string.play_buffering)
            }
            Text(message, Modifier.align(Alignment.Center).background(C.Surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp)).padding(18.dp), color = C.Text, fontSize = 18.sp)
        }
        if (terminal) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 520.dp).background(C.Surface, RoundedCornerShape(12.dp)).padding(26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(if (state.phase == PlayPhase.ENDED) R.string.play_ended else R.string.play_error), color = C.Text, fontSize = 23.sp)
                    if (state.phase == PlayPhase.ERROR) Text(stringResource(when (state.error) {
                        PlayError.AUTHENTICATION -> R.string.play_auth_error
                        PlayError.NETWORK -> R.string.play_network_error
                        PlayError.INVALID_STREAM -> R.string.play_invalid_error
                        PlayError.DECODER -> R.string.play_decoder_error
                        else -> R.string.play_error
                    }), color = C.Secondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.phase == PlayPhase.ERROR) TvButton(stringResource(R.string.play_retry), { session.retryNow(); show(Overlay.INFO) }, Modifier.focusRequester(controls))
                        TvButton(stringResource(R.string.test_stop), onExit, if (state.phase == PlayPhase.ENDED) Modifier.focusRequester(controls) else Modifier)
                    }
                }
            }
        }
    }
}
