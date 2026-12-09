package app.lunatv.player.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Modal focus boundary. Underlying screen remains composed and retains its state. */
@Composable
internal fun SidePanel(right: Boolean, width: Dp = D.NavigationPanelWidth, onClosed: () -> Unit,
                       onBack: (() -> Unit)? = null, dismissEnabled: Boolean = true, dismissOnRightKey: Boolean = false,
                       content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val closed by rememberUpdatedState(onClosed)
    val back by rememberUpdatedState(onBack)
    val canDismiss by rememberUpdatedState(dismissEnabled)
    fun close() { if (canDismiss) visibility.targetState = false }
    LaunchedEffect(visibility.isIdle, visibility.currentState, visibility.targetState) {
        if (visibility.isIdle && !visibility.currentState && !visibility.targetState) closed()
    }
    Dialog(onDismissRequest = { if (canDismiss) { if (back != null) back?.invoke() else close() } },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f))
            .onPreviewKeyEvent { event ->
                if (!dismissOnRightKey || event.key != Key.DirectionRight) false
                else {
                    if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) close()
                    true
                }
            }) {
            val panelWidth = width.coerceAtMost(maxWidth * 0.65f)
            AnimatedVisibility(visibleState = visibility,
                modifier = Modifier.align(if (right) Alignment.CenterEnd else Alignment.CenterStart),
                enter = slideInHorizontally(tween(160)) { if (right) it else -it },
                exit = slideOutHorizontally(tween(140)) { if (right) it else -it }) {
                Column(Modifier.width(panelWidth).fillMaxHeight().background(C.Navigation).padding(D.DrawerPadding)) {
                    content(::close)
                }
            }
        }
    }
}
