package app.lunatv.player.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

object LunaColors {
    val Background = Color(0xFF151B23)
    val Navigation = Color(0xFF1D2631)
    // Only the compact/expanded section rail uses this lighter background.
    // Playlist tree, catalogue and other panels retain Navigation.
    val NavigationRail = Color(0xFF273442)
    val Surface = Color(0xFF273442)
    val Raised = Color(0xFF344353)
    val Accent = Color(0xFF529BCB)
    val Focus = Color(0xFF344D65)
    val Text = Color(0xFFF1F4F8)
    val Secondary = Color(0xFFAEBCC9)
    val Divider = Color(0xFF394C60)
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
