package app.lunatv.player.ui.components

import android.os.SystemClock
import android.view.KeyEvent
import app.lunatv.core.RemoteBindingAction
import app.lunatv.core.RemoteButton
import app.lunatv.core.RemoteGestures
import app.lunatv.core.RemotePressActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shared, UI-thread gesture scheduling. There is no periodic polling while
 * the player or catalog is idle. Dispatch uses the current composition's context. */
internal class RemoteGestureDriver(private val scope: CoroutineScope,
    private val dispatch: (RemoteBindingAction) -> Unit) {
    private val gestures = RemoteGestures()
    private var timer: Job? = null

    fun cancel() {
        timer?.cancel()
        timer = null
        gestures.cancel()
    }

    fun down(button: RemoteButton, actions: RemotePressActions) {
        gestures.down(button, SystemClock.uptimeMillis(), actions).forEach(dispatch)
        schedule()
    }

    fun up(button: RemoteButton) {
        gestures.up(button, SystemClock.uptimeMillis()).forEach(dispatch)
        schedule()
    }

    private fun schedule() {
        timer?.cancel()
        timer = null
        if (gestures.nextDeadline() == null) return
        timer = scope.launch {
            while (true) {
                val deadline = gestures.nextDeadline() ?: break
                delay((deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L))
                gestures.tick(SystemClock.uptimeMillis()).forEach(dispatch)
            }
        }
    }
}

/** Normalized Android key codes. System-reserved keys, including Back, are not remapped. */
internal fun remoteButton(code: Int, live: Boolean): RemoteButton? = when (code) {
    KeyEvent.KEYCODE_MENU -> RemoteButton.MENU
    KeyEvent.KEYCODE_INFO -> RemoteButton.INFO
    KeyEvent.KEYCODE_PROG_RED -> RemoteButton.RED
    KeyEvent.KEYCODE_PROG_GREEN -> RemoteButton.GREEN
    KeyEvent.KEYCODE_PROG_YELLOW -> RemoteButton.YELLOW
    KeyEvent.KEYCODE_PROG_BLUE -> RemoteButton.BLUE
    KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> RemoteButton.AUDIO
    KeyEvent.KEYCODE_CAPTIONS -> RemoteButton.SUBTITLES
    KeyEvent.KEYCODE_GUIDE -> RemoteButton.GUIDE
    KeyEvent.KEYCODE_CHANNEL_UP -> RemoteButton.CHANNEL_UP
    KeyEvent.KEYCODE_CHANNEL_DOWN -> RemoteButton.CHANNEL_DOWN
    KeyEvent.KEYCODE_SETTINGS -> RemoteButton.SETTINGS
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
        RemoteButton.OK.takeIf { live }
    KeyEvent.KEYCODE_DPAD_UP -> RemoteButton.UP.takeIf { live }
    KeyEvent.KEYCODE_DPAD_DOWN -> RemoteButton.DOWN.takeIf { live }
    KeyEvent.KEYCODE_DPAD_LEFT -> RemoteButton.LEFT.takeIf { live }
    KeyEvent.KEYCODE_DPAD_RIGHT -> RemoteButton.RIGHT.takeIf { live }
    else -> null
}
