package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.ConfirmAction
import app.lunatv.core.ConfirmPress
import app.lunatv.player.R
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.flow.first

/** Handle the entire native confirm gesture before TV Material's normal key click.
 * Touch/accessibility still use the button's ordinary onClick.
 */
@Composable
internal fun Modifier.contextPress(onOpen: () -> Unit, onContext: () -> Unit): Modifier {
    val press = remember { ConfirmPress() }
    val open by rememberUpdatedState(onOpen)
    val context by rememberUpdatedState(onContext)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { if (!windowFocused) press.cancel() }
    return onFocusChanged { if (!it.isFocused) press.cancel() }.onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        if (native.keyCode !in listOf(NativeKey.KEYCODE_DPAD_CENTER, NativeKey.KEYCODE_ENTER,
                NativeKey.KEYCODE_NUMPAD_ENTER, NativeKey.KEYCODE_BUTTON_A)) {
            if (event.type == KeyEventType.KeyDown) press.cancel()
            return@onPreviewKeyEvent false
        }
        when (event.type) {
            KeyEventType.KeyDown -> press.down(native.keyCode, native.eventTime, native.repeatCount != 0)
            KeyEventType.KeyUp -> when (press.up(native.keyCode, native.eventTime, native.isCanceled)) {
                ConfirmAction.OPEN -> open()
                ConfirmAction.CONTEXT -> context()
                null -> Unit
            }
            else -> Unit
        }
        true
    }
}

internal data class ContextAction(val label: String, val run: () -> Unit, val restoreFocus: Boolean = true,
                                  val selected: Boolean = false)
internal data class ContextTarget<T>(val item: T, val focus: FocusRequester)

/** Single right-hand overlay, no catalog disposal. Execute selected action after close animation. */
@Composable
internal fun ItemContextPanel(title: String?, target: FocusRequester?, actions: List<ContextAction>,
                              onClosed: () -> Unit) {
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    val window = LocalWindowInfo.current
    LaunchedEffect(restore) {
        val node = restore ?: return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos { }
        runCatching { node.requestFocus() }
        restore = null
    }
    if (title == null || target == null) return
    var pending by remember(title, target) { mutableStateOf<ContextAction?>(null) }
    val first = remember(target) { FocusRequester() }
    SidePanel(right = true, width = 300.dp, onClosed = {
        val action = pending
        onClosed()
        if (action == null || action.restoreFocus) restore = target
        action?.run?.invoke()
    }) { close ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(stringResource(R.string.ui_context_actions), color = C.Accent, fontSize = 12.sp)
            Text(title, color = C.Text, fontSize = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            actions.forEachIndexed { index, action ->
                SettingRow(action.label, { if (pending == null) { pending = action; close() } },
                    Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                    selected = action.selected)
            }
            if (actions.isNotEmpty()) LaunchedEffect(target) {
                repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
            }
        }
    }
}
