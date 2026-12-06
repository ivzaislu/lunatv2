package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import app.lunatv.core.*
import kotlinx.coroutines.delay

/** Existing press/hold/double mappings are respected outside playback for SETTINGS.
 * Other player-only actions do nothing here; default MENU/OPTIONS opens main navigation.
 */
@Composable
internal fun browseRemote(prefs: PlaybackPreferences?, enabled: Boolean, openMenu: () -> Unit,
                          openSettings: () -> Unit): Modifier {
    val focused = LocalWindowInfo.current.isWindowFocused
    val gestures = remember { RemoteGestures() }
    val captured = remember { mutableSetOf<Key>() }
    val dispatch by rememberUpdatedState<(RemoteBindingAction) -> Unit> {
        if (it == RemoteBindingAction.SETTINGS) openSettings()
        else if (it == RemoteBindingAction.OPTIONS) openMenu()
    }
    LaunchedEffect(enabled, focused, prefs) {
        gestures.cancel(); captured.clear()
        if (enabled && focused) while (true) {
            gestures.tick(android.os.SystemClock.uptimeMillis()).forEach(dispatch)
            delay(25)
        }
    }
    DisposableEffect(gestures) { onDispose { gestures.cancel() } }
    return Modifier.onPreviewKeyEvent { event ->
        if (!enabled || !focused) return@onPreviewKeyEvent false
        val code = event.nativeKeyEvent.keyCode
        if (code == NativeKey.KEYCODE_SETTINGS) {
            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) openSettings()
            return@onPreviewKeyEvent true
        }
        val button = when (code) {
            NativeKey.KEYCODE_MENU -> RemoteButton.MENU
            NativeKey.KEYCODE_INFO -> RemoteButton.INFO
            NativeKey.KEYCODE_PROG_RED -> RemoteButton.RED
            NativeKey.KEYCODE_PROG_GREEN -> RemoteButton.GREEN
            NativeKey.KEYCODE_PROG_YELLOW -> RemoteButton.YELLOW
            NativeKey.KEYCODE_PROG_BLUE -> RemoteButton.BLUE
            NativeKey.KEYCODE_MEDIA_AUDIO_TRACK -> RemoteButton.AUDIO
            NativeKey.KEYCODE_CAPTIONS -> RemoteButton.SUBTITLES
            else -> null
        }
        if (button == null) {
            if (event.type == KeyEventType.KeyDown) gestures.cancel()
            return@onPreviewKeyEvent false
        }
        val actions = (prefs ?: PlaybackPreferences()).remoteActions(button)
        val mapped = button == RemoteButton.MENU || listOf(actions.single, actions.double, actions.hold).any { it == RemoteBindingAction.SETTINGS }
        if (!mapped) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            if (!captured.add(event.key)) gestures.cancel()
            gestures.down(button, android.os.SystemClock.uptimeMillis(), actions).forEach(dispatch)
        } else if (event.type == KeyEventType.KeyUp && captured.remove(event.key)) {
            if (event.nativeKeyEvent.isCanceled) gestures.cancel()
            else gestures.up(button, android.os.SystemClock.uptimeMillis()).forEach(dispatch)
        }
        true
    }
}
