package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Explicit left-edge action. Do not intercept ordinary horizontal movement in grids or players. */
internal val LocalOpenMainMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

internal fun Modifier.openMenuOnLeft(open: (() -> Unit)?): Modifier = if (open == null) this else
    onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionLeft) false
        else {
            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) open()
            true
        }
    }

/** A modal window isolates focus from the underlying catalog without removing its composition. */
@Composable
internal fun MainMenu(section: Section, sourceCount: Int, label: @Composable (Section) -> String,
                      onDismiss: () -> Unit, onSelect: (Section) -> Unit) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    var pending by remember { mutableStateOf<Section?>(null) }
    val focus = remember { FocusRequester() }
    fun close(selection: Section? = null) {
        if (!visibility.targetState) return
        pending = selection
        visibility.targetState = false
    }
    LaunchedEffect(visibility.isIdle, visibility.currentState, visibility.targetState) {
        if (visibility.isIdle && !visibility.currentState && !visibility.targetState) {
            val selected = pending
            if (selected == null) onDismiss() else onSelect(selected)
        }
    }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)).onPreviewKeyEvent { event ->
            val closeKey = event.key == Key.DirectionRight || event.nativeKeyEvent.keyCode == NativeKey.KEYCODE_MENU
            if (closeKey && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) close()
            closeKey
        }) {
            AnimatedVisibility(visibleState = visibility, enter = slideInHorizontally(tween(160)) { -it },
                exit = slideOutHorizontally(tween(140)) { -it }) {
                Column(Modifier.width(D.RailWidth).fillMaxHeight().background(C.Navigation).padding(14.dp)
                    .testTag("main_drawer"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.brand), color = C.Accent, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(Section.entries, key = { it.name }) { item ->
                            TvButton(label(item), { close(item) },
                                Modifier.fillMaxWidth().then(if (item == section) Modifier.focusRequester(focus) else Modifier)
                                    .testTag("nav_" + item.name.lowercase()), selected = item == section)
                        }
                    }
                    Text(if (sourceCount == 0) stringResource(R.string.no_source) else stringResource(R.string.saved_count, sourceCount),
                        color = C.Secondary, fontSize = 12.sp)
                }
                LaunchedEffect(section) {
                    repeat(10) {
                        withFrameNanos { }
                        if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
                    }
                }
            }
        }
    }
}
