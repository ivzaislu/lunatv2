package app.lunatv.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*

/** The right drawer's Dialog receives system Back before the underlying Activity.
 * Register inner actions explicitly so Back closes local confirmations/tests before leaving their page.
 * Separate selection pages are handled first by SettingsPages.
 */
internal class SettingsBack {
    private val callbacks = LinkedHashMap<Any, () -> Unit>()
    private val inputs = LinkedHashMap<Any, () -> Unit>()
    fun addInput(key: Any, callback: () -> Unit) { inputs[key] = callback }
    fun removeInput(key: Any) { inputs.remove(key) }
    fun dispatchInput(): Boolean {
        val callback = inputs.values.lastOrNull() ?: return false
        callback()
        return true
    }
    fun add(key: Any, callback: () -> Unit) { callbacks[key] = callback }
    fun remove(key: Any) { callbacks.remove(key) }
    fun dispatch(): Boolean {
        val callback = callbacks.values.lastOrNull() ?: return false
        callback()
        return true
    }
    fun clear() { callbacks.clear(); inputs.clear() }
}

internal val LocalSettingsBack = staticCompositionLocalOf<SettingsBack?> { null }

@Composable
internal fun SettingsLocalBack(enabled: Boolean, action: () -> Unit) {
    val registry = LocalSettingsBack.current
    val active = enabled && LocalSettingsPageVisible.current
    val current by rememberUpdatedState(action)
    val token = remember { Any() }
    DisposableEffect(registry, active, token) {
        if (active) registry?.add(token) { current() }
        onDispose { registry?.remove(token) }
    }
    BackHandler(enabled = registry == null && active) { current() }
}

/** An active inline editor must consume Back before any page is popped. */
@Composable
internal fun SettingsInputBack(enabled: Boolean, action: () -> Unit) {
    val registry = LocalSettingsBack.current
    val active = enabled && LocalSettingsPageVisible.current
    val current by rememberUpdatedState(action)
    val token = remember { Any() }
    DisposableEffect(registry, active, token) {
        if (active) registry?.addInput(token) { current() }
        onDispose { registry?.removeInput(token) }
    }
    BackHandler(enabled = registry == null && active) { current() }
}
