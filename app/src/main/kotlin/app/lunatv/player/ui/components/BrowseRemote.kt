package app.lunatv.player.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import app.lunatv.core.*

/** Existing press/hold/double mappings are respected outside playback for SETTINGS.
 * Other player-only actions do nothing here; default MENU/OPTIONS opens main navigation.
 */
@Composable
internal fun browseRemote(prefs: PlaybackPreferences?, enabled: Boolean, openMenu: () -> Unit,
                          openSettings: () -> Unit): Modifier {
    val focused = LocalWindowInfo.current.isWindowFocused
    val scope = rememberCoroutineScope()
    val captured = remember { mutableSetOf<Key>() }
    val dispatch by rememberUpdatedState<(RemoteBindingAction) -> Unit> {
        if (it == RemoteBindingAction.SETTINGS) openSettings()
        else if (it == RemoteBindingAction.OPTIONS) openMenu()
    }
    val gestures = remember(scope) { RemoteGestureDriver(scope) { dispatch(it) } }
    LaunchedEffect(enabled, focused, prefs) { gestures.cancel(); captured.clear() }
    DisposableEffect(gestures) { onDispose { gestures.cancel() } }
    return Modifier.onPreviewKeyEvent { event ->
        if (!enabled || !focused) return@onPreviewKeyEvent false
        val button = remoteButton(event.nativeKeyEvent.keyCode, live = false)
        if (button == null) {
            if (event.type == KeyEventType.KeyDown) gestures.cancel()
            return@onPreviewKeyEvent false
        }
        val actions = (prefs ?: PlaybackPreferences()).remoteActions(button)
        val mapped = button == RemoteButton.MENU || button == RemoteButton.SETTINGS ||
            listOf(actions.single, actions.double, actions.hold).any { it == RemoteBindingAction.SETTINGS || it == RemoteBindingAction.OPTIONS }
        if (!mapped) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            if (!captured.add(event.key)) gestures.cancel()
            gestures.down(button, actions)
        } else if (event.type == KeyEventType.KeyUp && captured.remove(event.key)) {
            if (event.nativeKeyEvent.isCanceled) gestures.cancel()
            else gestures.up(button)
        }
        true
    }
}
