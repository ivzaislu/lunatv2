package app.lunatv.player.ui.settings

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.playback.*
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackTestScreen(prefs: PlaybackPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val engine = remember { Media3Engine(context) }
    val state by engine.state.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(true) }
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(engine, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) engine.stop()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            engine.release()
        }
    }
    LaunchedEffect(engine) {
        while (true) { delay(500); engine.refreshState() }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.test_playback), color = C.Text, fontSize = 22.sp)
        Text(stringResource(R.string.test_stream_hint), color = C.Secondary, fontSize = 13.sp)
        BasicTextField(url, { if (it.length <= 8192) url = it }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp), cursorBrush = SolidColor(C.Accent),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .border(1.dp, if (focused) C.Accent else C.Divider).background(C.Surface).padding(10.dp))
        TvButton(stringResource(if (live) R.string.nav_tv else R.string.nav_movies), { live = !live })
        TvButton(stringResource(R.string.test_play), {
            engine.play(PlayableStream(url.trim()), if (live) PlaybackKind.LIVE else PlaybackKind.VOD, prefs)
        }, enabled = url.isNotBlank())
        AndroidView(
            factory = { ctx ->
                AspectRatioFrameLayout(ctx).apply {
                    val surface = SurfaceView(ctx)
                    addView(surface, android.widget.FrameLayout.LayoutParams(-1, -1))
                    engine.attach(surface)
                }
            },
            update = { frame ->
                frame.resizeMode = when (prefs.picture) {
                    PictureMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    PictureMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    PictureMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
                frame.setAspectRatio(if (state.width > 0 && state.height > 0)
                    state.width.toFloat() * state.pixelRatio / state.height else 16f / 9f)
            },
            modifier = Modifier.fillMaxWidth().height(170.dp).background(Color.Black),
        )
        Text(stringResource(when (state.phase) {
            PlayPhase.IDLE -> R.string.play_idle
            PlayPhase.BUFFERING -> R.string.play_buffering
            PlayPhase.PLAYING -> R.string.play_playing
            PlayPhase.PAUSED -> R.string.play_paused
            PlayPhase.ENDED -> R.string.play_ended
            PlayPhase.ERROR -> R.string.play_error
        }) + if (state.width > 0) " · " + state.width + " × " + state.height else "", color = C.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(if (state.phase == PlayPhase.PLAYING) R.string.test_pause else R.string.test_play),
                { if (state.phase == PlayPhase.PLAYING) engine.pause() else engine.resume() },
                enabled = state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.PAUSED)
            TvButton(stringResource(R.string.test_stop), engine::stop)
        }
        if (state.seekable) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("−10 s", { engine.seekTo(state.positionMs - 10000) })
            TvButton("+10 s", { engine.seekTo(state.positionMs + 10000) })
        }
        TvButton(stringResource(R.string.back), onBack)
    }
}
