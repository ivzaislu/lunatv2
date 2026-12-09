package app.lunatv.player.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Shared TV text roles. Explicit line heights prevent a small value/hint
 * inside a Material button from inheriting the button's larger line height.
 * Keep the system font: no bundled font or settings-only typography. */
object LunaTypography {
    private val base = TextStyle(fontFamily = FontFamily.Default, letterSpacing = 0.sp)
    val MenuLabel = base.copy(fontSize = LunaDimensions.ListLabelSize,
        lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val MenuSelected = MenuLabel.copy(fontWeight = FontWeight.SemiBold)
    val MenuValue = base.copy(fontSize = LunaDimensions.ListValueSize,
        lineHeight = 16.sp, fontWeight = FontWeight.Normal)
    val MenuHint = base.copy(fontSize = LunaDimensions.ListHintSize,
        lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    val PanelTitle = base.copy(fontSize = 20.sp,
        lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val SectionHeading = MenuValue.copy(fontWeight = FontWeight.Medium)
    val Brand = PanelTitle.copy(fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
    val FieldValue = MenuLabel.copy(fontWeight = FontWeight.Normal)
}
