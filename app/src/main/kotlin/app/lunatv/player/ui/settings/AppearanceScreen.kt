package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.AppearancePreferences
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
internal fun AppearanceScreen(onBack: () -> Unit) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val saved by settings.appearance.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var failed by remember { mutableStateOf(false) }
    fun change(update: (AppearancePreferences) -> AppearancePreferences) {
        scope.launch {
            try { settings.updateAppearance(update); failed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
    }
    val p = saved
    if (p == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary); return }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsHeading(stringResource(R.string.settings_group_vod))
        SettingChoice(stringResource(R.string.ui_poster_columns), (5..8).toList(), p.posterColumns,
            { it.toString() }, Modifier.focusRequester(first)) { value -> change { it.copy(posterColumns = value) } }
        SettingRow(stringResource(R.string.settings_show_year), { change { it.copy(showYear = !it.showYear) } },
            value = stringResource(if (p.showYear) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showYear) "●" else "○")
        SettingRow(stringResource(R.string.settings_show_rating), { change { it.copy(showRating = !it.showRating) } },
            value = stringResource(if (p.showRating) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showRating) "●" else "○")
        SettingsHeading(stringResource(R.string.nav_tv))
        SettingRow(stringResource(R.string.settings_show_logos), { change { it.copy(showChannelLogos = !it.showChannelLogos) } },
            value = stringResource(if (p.showChannelLogos) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showChannelLogos) "●" else "○")
        SettingRow(stringResource(R.string.settings_preview_enabled), { change { it.copy(previewEnabled = !it.previewEnabled) } },
            value = stringResource(if (p.previewEnabled) R.string.source_enabled else R.string.source_disabled),
            hint = stringResource(R.string.settings_preview_hint),
            symbol = if (p.previewEnabled) "●" else "○")
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
    }
}
