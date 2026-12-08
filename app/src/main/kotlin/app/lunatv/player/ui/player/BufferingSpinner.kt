package app.lunatv.player.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

@Composable
internal fun BufferingSpinner(modifier: Modifier = Modifier) {
    val rotation = rememberInfiniteTransition(label = "buffering").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing)), label = "rotation")
    Canvas(modifier.size(42.dp)) {
        val width = 3.dp.toPx()
        drawArc(Color.White, rotation.value, 270f, useCenter = false,
            topLeft = Offset(width / 2, width / 2), size = Size(size.width - width, size.height - width),
            style = Stroke(width, cap = StrokeCap.Round))
    }
}
