package app.lunatv.player.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Indicators are drawn within the focusable row, not separate clickable targets.
 * D-pad Up/Down moves between rows; OK activates exactly one action. No animation
 * or scale changes are needed for weak TVs. */
@Composable
private fun SettingsSwitch(checked: Boolean, focused: Boolean, enabled: Boolean) {
    val accent = if (focused) Color(0xFF176D9D) else C.Accent
    val inactive = if (focused) Color(0xFF6D7B89) else C.Secondary
    Canvas(Modifier.size(36.dp, 24.dp)) {
        val alpha = if (enabled) 1f else .45f
        val radius = 8.dp.toPx()
        val trackHeight = 12.dp.toPx()
        drawRoundRect(
            color = (if (checked) accent else inactive).copy(alpha = alpha * .38f),
            topLeft = Offset(3.dp.toPx(), (size.height - trackHeight) / 2),
            size = Size(size.width - 6.dp.toPx(), trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2)
        )
        drawCircle((if (checked) accent else inactive).copy(alpha = alpha), radius,
            Offset(if (checked) size.width - radius - 2.dp.toPx() else radius + 2.dp.toPx(), size.height / 2))
    }
}

@Composable
private fun PlaylistCheck(checked: Boolean, focused: Boolean, enabled: Boolean) {
    val color = if (checked) {
        if (focused) Color(0xFF176D9D) else C.Accent
    } else if (focused) C.Focus else C.Secondary
    Canvas(Modifier.size(24.dp)) {
        val alpha = if (enabled) 1f else .45f
        val radius = 9.dp.toPx()
        if (checked) {
            drawCircle(color.copy(alpha = alpha), radius)
            val ink = C.Background.copy(alpha = alpha)
            val width = 2.dp.toPx()
            val a = center + Offset(-4.dp.toPx(), 0f)
            val b = center + Offset(-1.dp.toPx(), 3.dp.toPx())
            val c = center + Offset(5.dp.toPx(), -4.dp.toPx())
            drawLine(ink, a, b, strokeWidth = width, cap = StrokeCap.Round)
            drawLine(ink, b, c, strokeWidth = width, cap = StrokeCap.Round)
        } else drawCircle(color.copy(alpha = alpha), radius, style = Stroke(1.7.dp.toPx()))
    }
}

@Composable
internal fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                        value: String? = null, hint: String? = null, symbol: String = "",
                        selected: Boolean = false, enabled: Boolean = true, channelTitle: Boolean = false,
                        checked: Boolean? = null, playlistEnabled: Boolean? = null) {
    // Migrate existing boolean rows consistently; explicit checked overrides
    // legacy dot glyphs. A playlist indicator is status, not a second toggle.
    val toggle = checked ?: when (symbol) { "●" -> true; "○" -> false; else -> null }
    var focused by remember { mutableStateOf(false) }
    val semantic = if (toggle != null) Modifier.semantics {
        role = Role.Switch
        toggleableState = if (toggle) ToggleableState.On else ToggleableState.Off
    } else Modifier
    val highlight = enabled && focused
    val primary = when {
        !enabled -> C.Secondary
        highlight -> C.Background
        channelTitle -> C.Accent
        else -> C.Text
    }
    val secondary = if (highlight) C.Focus else C.Secondary
    val focusFill = Color(0xFFDCEBF6)
    Button(onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp)
            .onFocusChanged { focused = it.isFocused }.then(semantic),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent, contentColor = C.Text,
            focusedContainerColor = focusFill, focusedContentColor = C.Background,
            pressedContainerColor = focusFill, pressedContentColor = C.Background
        ),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (playlistEnabled != null) PlaylistCheck(playlistEnabled, highlight, enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = primary, fontSize = 16.sp,
                    fontWeight = if (channelTitle || highlight) FontWeight.Medium else null,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (value != null) Text(value, color = secondary, fontSize = 13.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (hint != null) Text(hint, color = secondary, fontSize = 12.sp)
            }
            when {
                toggle != null && playlistEnabled == null -> SettingsSwitch(toggle, highlight, enabled)
                playlistEnabled != null -> Unit
                symbol == "✓" || selected -> PlaylistCheck(true, highlight, enabled)
                symbol.isNotEmpty() -> Text(symbol, color = primary, fontSize = 16.sp)
            }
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
