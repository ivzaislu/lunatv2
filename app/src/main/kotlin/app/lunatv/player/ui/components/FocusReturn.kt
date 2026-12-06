package app.lunatv.player.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Records only actual focus in the underlying browse window. A disposed node is never restored. */
internal class FocusReturn {
    private var current: FocusRequester? = null
    private var saved: FocusRequester? = null
    private var owner: String? = null
    fun focused(node: FocusRequester) { current = node }
    fun removed(node: FocusRequester) {
        if (current === node) current = null
        if (saved === node) saved = null
    }
    fun capture(section: String) {
        if (owner != null) return
        owner = section
        saved = current
    }
    fun consume(section: String): FocusRequester? {
        val result = saved.takeIf { owner == section }
        saved = null
        owner = null
        return result
    }
}

internal val LocalFocusReturn = staticCompositionLocalOf<FocusReturn?> { null }

@Composable
internal fun Modifier.returnFocus(): Modifier {
    val registry = LocalFocusReturn.current ?: return this
    val node = remember { FocusRequester() }
    DisposableEffect(registry, node) { onDispose { registry.removed(node) } }
    return focusRequester(node).onFocusChanged { if (it.isFocused) registry.focused(node) }
}
