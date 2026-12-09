package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.ui.components.TvActionSurface
import app.lunatv.player.ui.components.TvCheckIndicator
import app.lunatv.player.ui.components.TvSwitchIndicator
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T

/** Settings composes shared Luna controls; no local theme or focus treatment. */
@Composable
internal fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                        value: String? = null, hint: String? = null, symbol: String = "",
                        selected: Boolean = false, enabled: Boolean = true, channelTitle: Boolean = false,
                        checked: Boolean? = null, playlistEnabled: Boolean? = null) {
    val toggle = checked ?: when (symbol) { "●" -> true; "○" -> false; else -> null }
    val semantic = if (toggle != null) Modifier.semantics {
        role = Role.Switch
        toggleableState = if (toggle) ToggleableState.On else ToggleableState.Off
    } else Modifier
    val primary = when {
        !enabled -> C.Secondary
        channelTitle -> C.Accent
        else -> C.Text
    }
    TvActionSurface(onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().then(semantic),
        base = Color.Transparent, normalText = C.Text,
        contentPadding = PaddingValues(horizontal = D.PanelPadding, vertical = D.ListRowVerticalPadding)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(D.PanelPadding)) {
            if (playlistEnabled != null) TvCheckIndicator(playlistEnabled, enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(D.ListLabelGap)) {
                Text(label, color = primary, style = if (channelTitle) T.MenuSelected else T.MenuLabel,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (value != null) Text(value, color = C.Secondary, style = T.MenuValue,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (hint != null) Text(hint, color = C.Secondary, style = T.MenuHint)
            }
            when {
                toggle != null && playlistEnabled == null -> TvSwitchIndicator(toggle, enabled)
                playlistEnabled != null -> Unit
                symbol == "✓" || selected -> TvCheckIndicator(true, enabled)
                symbol.isNotEmpty() -> Text(symbol, color = primary, style = T.MenuLabel)
            }
        }
    }
}

@Composable
internal fun SettingsHeading(label: String) {
    Text(label, color = C.Accent, style = T.SectionHeading,
        modifier = Modifier.padding(start = D.PanelPadding, top = D.HeadingTopPadding, bottom = D.ListLabelGap))
}

/** Choices are a separate page, never a list inserted below the row. */
@Composable
internal fun <T> SettingChoice(label: String, values: List<T>, selected: T, title: @Composable (T) -> String,
                               modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    val navigator = LocalSettingsPages.current
    val change by rememberUpdatedState(onChange)
    val choices by rememberUpdatedState(values)
    val selection by rememberUpdatedState(selected)
    val labelFor by rememberUpdatedState(title)
    SettingsPageLink(label, modifier = modifier, value = title(selected), enabled = values.isNotEmpty()) { first ->
        val options = choices
        val target = options.indexOf(selection).coerceAtLeast(0)
        val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = target)
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), state = list,
            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            items(options.size) { index ->
                val option = options[index]
                SettingRow(labelFor(option), {
                    // Return to the original row before applying its selection.
                    navigator.pop()
                    change(option)
                }, Modifier.then(if (index == target) Modifier.focusRequester(first) else Modifier),
                    playlistEnabled = option == selection)
            }
        }
        LaunchedEffect(Unit) {
            if (options.isNotEmpty()) {
                list.scrollToItem(target)
                repeat(6) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
            }
        }
    }
}
