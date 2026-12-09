package app.lunatv.player.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Compact TV action with an accessible text label even when the visible face is a symbol. */
@Composable
internal fun CompactAction(symbol: String, label: String, onClick: () -> Unit,
                           modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true) {
    Button(onClick = onClick, enabled = enabled,
        modifier = modifier.returnFocus().size(width = 40.dp, height = 36.dp).lunaFocusFrame(enabled = enabled).semantics { contentDescription = label },
        shape = ButtonDefaults.shape(shape = D.ButtonShape),
        border = app.lunatv.player.ui.theme.lunaButtonBorder(),
        colors = lunaButtonColors(selected),
        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(4.dp)) {
        if (selected && enabled) Text(symbol, color = C.Accent, fontSize = 19.sp, maxLines = 1)
        else Text(symbol, fontSize = 19.sp, maxLines = 1)
    }
}
