package app.lunatv.player.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

object LunaColors {
    val Background = Color(0xFF171A1D)
    val Navigation = Color(0xFF1E2226)
    val Surface = Color(0xFF292E32)
    val Raised = Color(0xFF343B40)
    val Accent = Color(0xFF78A8A3)
    val Focus = Color(0xFF365B58)
    val Text = Color(0xFFE6E9E8)
    val Secondary = Color(0xFFA6AFB1)
    val Divider = Color(0xFF394146)
}
private val scheme = darkColorScheme(
    primary = LunaColors.Accent,
    onPrimary = LunaColors.Background,
    background = LunaColors.Background,
    onBackground = LunaColors.Text,
    surface = LunaColors.Surface,
    onSurface = LunaColors.Text,
    surfaceVariant = LunaColors.Raised,
    onSurfaceVariant = LunaColors.Secondary,
)
@Composable
fun LunaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
