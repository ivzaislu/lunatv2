package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.Layout
import androidx.tv.material3.Text
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T

/** A stack inside the existing right drawer, not another dialog or a new theme.
 * Keep earlier pages composed to retain scroll, unsaved forms and coroutine scopes.
 * Only the top page is placed: earlier controls do not participate in D-pad search. */
internal class SettingsPages {
    internal class Page(val title: String, val restore: () -> Unit,
                        val content: @Composable () -> Unit)
    var stack by mutableStateOf<List<Page>>(emptyList())
        private set
    fun push(page: Page) { stack = stack + page }
    fun pop(): Boolean {
        val page = stack.lastOrNull() ?: return false
        stack = stack.dropLast(1)
        page.restore()
        return true
    }
    fun popIfCurrent(page: Page): Boolean = if (stack.lastOrNull() === page) pop() else false
    fun clear() { stack = emptyList() }
}

internal val LocalSettingsPageVisible = staticCompositionLocalOf { true }

internal val LocalSettingsPages = staticCompositionLocalOf<SettingsPages> {
    error("Settings page host missing")
}

@Composable
internal fun SettingsPageHost(navigator: SettingsPages, content: @Composable () -> Unit) {
    val pages = navigator.stack
    CompositionLocalProvider(LocalSettingsPages provides navigator) {
        Layout(modifier = Modifier.fillMaxSize(), content = {
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalSettingsPageVisible provides pages.isEmpty()) { content() }
            }
            pages.forEach { page ->
                key(page) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                        Text(page.title, modifier = Modifier.fillMaxWidth(), color = C.Text, style = T.PanelTitle,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            CompositionLocalProvider(LocalSettingsPageVisible provides (page === pages.lastOrNull())) {
                                page.content()
                            }
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val measured = measurables.map { it.measure(constraints) }
            val top = measured.last()
            layout(top.width, top.height) { top.placeRelative(0, 0) }
        }
    }
}

/** Open a real next page while retaining the caller's state and focus target. */
@Composable
internal fun SettingsPageLink(label: String, modifier: Modifier = Modifier, value: String? = null,
                              enabled: Boolean = true, hint: String? = null, channelTitle: Boolean = false,
                              content: @Composable (FocusRequester) -> Unit) {
    val navigator = LocalSettingsPages.current
    val current by rememberUpdatedState(content)
    val row = remember { FocusRequester() }
    var restore by remember { mutableStateOf(false) }
    SettingRow(label, {
        val first = FocusRequester()
        navigator.push(SettingsPages.Page(label, restore = { restore = true }) { current(first) })
    }, modifier.focusRequester(row), value = value, hint = hint, symbol = "›", enabled = enabled,
        channelTitle = channelTitle)
    LaunchedEffect(restore) {
        if (restore) {
            repeat(6) {
                withFrameNanos {}
                if (runCatching { row.requestFocus() }.isSuccess) {
                    restore = false
                    return@LaunchedEffect
                }
            }
            restore = false
        }
    }
}

/** Destructive actions use the same next-page navigation as normal choices.
 * Back or Cancel is safe; initial focus is always on Cancel. */
@Composable
internal fun SettingsConfirmLink(label: String, confirmLabel: String, onConfirm: () -> Unit,
                                 modifier: Modifier = Modifier, enabled: Boolean = true,
                                 message: String? = null,
                                 cancelLabel: String = androidx.compose.ui.res.stringResource(app.lunatv.player.R.string.cancel)) {
    val action by rememberUpdatedState(onConfirm)
    SettingsPageLink(label, modifier = modifier, enabled = enabled) { first ->
        val navigator = LocalSettingsPages.current
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            if (message != null) Text(message, color = C.Secondary, style = T.MenuValue)
            SettingRow(confirmLabel, { navigator.pop(); action() })
            SettingRow(cancelLabel, { navigator.pop() }, Modifier.focusRequester(first))
        }
        LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    }
}
