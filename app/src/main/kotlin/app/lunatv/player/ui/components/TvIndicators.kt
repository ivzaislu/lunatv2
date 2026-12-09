package app.lunatv.player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Passive indicators for use inside a single D-pad focus target.
 * The containing action owns click handling and accessibility semantics.
 * Colors always come from the shared Luna theme. */
@Composable
internal fun TvSwitchIndicator(checked: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Canvas(modifier.size(D.SwitchWidth, D.IndicatorSize)) {
        val alpha = if (enabled) 1f else .45f
        val color = if (checked) C.Accent else C.Secondary
        val radius = D.SwitchThumbRadius.toPx()
        val trackHeight = D.SwitchTrackHeight.toPx()
        val inset = (size.height - radius * 2) / 2
        drawRoundRect(
            color = color.copy(alpha = alpha * .38f),
            topLeft = Offset(inset, (size.height - trackHeight) / 2),
            size = Size(size.width - inset * 2, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2)
        )
        drawCircle(color.copy(alpha = alpha), radius,
            Offset(if (checked) size.width - radius - inset / 2 else radius + inset / 2, size.height / 2))
    }
}

@Composable
internal fun TvCheckIndicator(checked: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Canvas(modifier.size(D.IndicatorSize)) {
        val alpha = if (enabled) 1f else .45f
        val radius = D.CheckRadius.toPx()
        val color = if (checked) C.Accent else C.Secondary
        if (checked) {
            drawCircle(color.copy(alpha = alpha), radius)
            val ink = C.Background.copy(alpha = alpha)
            val width = radius * 2 / 9
            val a = center + Offset(-radius * 4 / 9, 0f)
            val b = center + Offset(-radius / 9, radius / 3)
            val c = center + Offset(radius * 5 / 9, -radius * 4 / 9)
            drawLine(ink, a, b, strokeWidth = width, cap = StrokeCap.Round)
            drawLine(ink, b, c, strokeWidth = width, cap = StrokeCap.Round)
        } else drawCircle(color.copy(alpha = alpha), radius, style = Stroke(radius * 1.7f / 9))
    }
}
