package app.lunatv.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                        value: String? = null, hint: String? = null, symbol: String = "›",
                        selected: Boolean = false, enabled: Boolean = true) {
    var focused by remember { mutableStateOf(false) }
    Button(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 40.dp)
        .onFocusChanged { focused = it.isFocused }.border(2.dp, if (focused) C.Accent else Color.Transparent, D.ButtonShape),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        colors = ButtonDefaults.colors(containerColor = if (selected) C.Focus else C.Surface,
            contentColor = C.Text, focusedContainerColor = C.Focus, focusedContentColor = C.Text),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = if (enabled) C.Text else C.Secondary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (value != null) Text(value, color = C.Accent, fontSize = 12.sp)
                if (hint != null) Text(hint, color = C.Secondary, fontSize = 11.sp)
            }
            if (symbol.isNotEmpty()) Text(symbol, color = C.Text, fontSize = 16.sp)
        }
    }
}

@Composable
internal fun SettingsHeading(label: String) {
    Text(label, color = C.Accent, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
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
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingRow(label, { if (expanded) close() else expanded = true },
            modifier.focusRequester(row), value = title(selected), symbol = if (expanded) "⌃" else "›")
        if (expanded) {
            val target = values.indexOf(selected).coerceAtLeast(0)
            values.forEachIndexed { index, value ->
                SettingRow(title(value), { onChange(value); close() },
                    Modifier.padding(start = 12.dp).then(if (index == target) Modifier.focusRequester(choice) else Modifier),
                    symbol = if (value == selected) "✓" else "", selected = value == selected)
            }
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { choice.requestFocus() } }
        }
        LaunchedEffect(expanded, restore) {
            if (!expanded && restore) { withFrameNanos {}; runCatching { row.requestFocus() }; restore = false }
        }
    }
}
