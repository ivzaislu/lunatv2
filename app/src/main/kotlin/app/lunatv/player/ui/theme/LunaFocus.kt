package app.lunatv.player.ui.theme

import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Border

/** One TV focus treatment, independent of selection and of layout size.
 * The border is drawn inside the existing bounds, so lazy rows do not shift or clip
 * a scaled neighbor. No shadow layers or per-frame animation on low-power TVs.
 */
internal fun Modifier.lunaFrame(shape: Shape, highlighted: Boolean,
                                idleColor: Color = Color.Transparent): Modifier =
    if (highlighted) border(2.dp, LunaColors.Accent, shape)
    else if (idleColor != Color.Transparent) border(1.dp, idleColor, shape)
    else this

/** Install before the component's focus target; preserves caller key/focus modifiers. */
@Composable
internal fun Modifier.lunaFocusFrame(shape: Shape = LunaDimensions.ButtonShape,
                                     enabled: Boolean = true,
                                     idleColor: Color = Color.Transparent,
                                     selected: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    // A selected destination stays visible when focus moves elsewhere.
    // The existing 2 dp bright focus frame always wins over the quiet 1 dp selection frame.
    val restColor = if (selected) LunaColors.Accent.copy(alpha = .65f) else idleColor
    return onFocusChanged { focused = it.isFocused }
        .lunaFrame(shape, enabled && focused, restColor)
}

@Composable
internal fun lunaButtonColors(selected: Boolean = false, base: Color = LunaColors.Surface,
                              normalText: Color = LunaColors.Text) = ButtonDefaults.colors(
    containerColor = if (selected) LunaColors.Raised else base,
    contentColor = if (selected) LunaColors.Text else normalText,
    focusedContainerColor = LunaColors.Focus,
    focusedContentColor = LunaColors.Text,
    pressedContainerColor = LunaColors.Focus,
    pressedContentColor = LunaColors.Text,
)

/** TV Material's default focusedDisabledBorder uses its own capsule shape,
 * even when a rectangular ButtonShape is supplied. Luna owns the focus frame
 * for every state, including buttons that become disabled while focused. */
@Composable
internal fun lunaButtonBorder() = ButtonDefaults.border(
    border = Border.None,
    focusedBorder = Border.None,
    pressedBorder = Border.None,
    disabledBorder = Border.None,
    focusedDisabledBorder = Border.None
)
