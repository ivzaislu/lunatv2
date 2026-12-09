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

/** Explicit in-place selection. Back closes choices before leaving the settings page. */
@Composable
internal fun <T> SettingChoice(label: String, values: List<T>, selected: T, title: @Composable (T) -> String,
                               modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val choice = remember { FocusRequester() }
    fun close() { expanded = false; restore = true }
    SettingsLocalBack(expanded, ::close)
    Column(verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(label, { if (expanded) close() else expanded = true },
            modifier.focusRequester(row), value = title(selected), symbol = if (expanded) "⌃" else "›")
        if (expanded) {
            val target = values.indexOf(selected).coerceAtLeast(0)
            values.forEachIndexed { index, value ->
                SettingRow(title(value), { onChange(value); close() },
                    Modifier.padding(start = D.PanelPadding).then(if (index == target) Modifier.focusRequester(choice) else Modifier),
                    symbol = if (value == selected) "✓" else "", selected = value == selected)
            }
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { choice.requestFocus() } }
        }
        LaunchedEffect(expanded, restore) {
            if (!expanded && restore) { withFrameNanos {}; runCatching { row.requestFocus() }; restore = false }
        }
    }
}
