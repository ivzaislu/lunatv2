package app.lunatv.player.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.lunaFocusFrame

/** Shared TV action surface: the same shape, focus frame, colors and stable
 * bounds for regular buttons and richer list rows. Content may include
 * passive indicators; it must not add another focusable action. */
@Composable
internal fun TvActionSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    base: Color = C.Surface,
    normalText: Color = C.Secondary,
    contentPadding: PaddingValues = PaddingValues(horizontal = D.PanelPadding, vertical = D.ListRowVerticalPadding),
    content: @Composable RowScope.() -> Unit
) {
    val selection = if (selected) Modifier.semantics { this.selected = true } else Modifier
    Button(onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = D.ButtonHeight).then(selection)
            .lunaFocusFrame(enabled = enabled, selected = selected),
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        border = app.lunatv.player.ui.theme.lunaButtonBorder(),
        contentPadding = contentPadding,
        colors = lunaButtonColors(selected, base = base, normalText = normalText),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        content = content)
}
