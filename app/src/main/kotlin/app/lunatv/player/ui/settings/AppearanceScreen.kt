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
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.PreviewMode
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
    var editingOsd by remember { mutableStateOf(false) }
    var restoreOsd by remember { mutableStateOf(false) }
    val osdRow = remember { FocusRequester() }
    fun change(update: (AppearancePreferences) -> AppearancePreferences) {
        scope.launch {
            try { settings.updateAppearance(update); failed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
    }
    val p = saved
    if (p == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary); return }
    if (editingOsd) {
        Column(Modifier.fillMaxSize()) {
            if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
            OsdLayoutEditor(p.osdLayout, { update -> change { it.copy(osdLayout = update(it.osdLayout)) } }) {
                editingOsd = false; restoreOsd = true
            }
        }
        return
    }
    LaunchedEffect(restoreOsd) {
        withFrameNanos {}
        runCatching { (if (restoreOsd) osdRow else first).requestFocus() }
    }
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
        if (p.showChannelLogos)
            SettingChoice(stringResource(R.string.settings_logo_source), ChannelLogoSource.entries.toList(),
                p.channelLogoSource, { source -> stringResource(when (source) {
                    ChannelLogoSource.PLAYLIST_FIRST -> R.string.logo_playlist_first
                    ChannelLogoSource.EPG_FIRST -> R.string.logo_epg_first
                    ChannelLogoSource.PLAYLIST_ONLY -> R.string.logo_playlist_only
                    ChannelLogoSource.EPG_ONLY -> R.string.logo_epg_only
                }) }) { source -> change { it.copy(channelLogoSource = source) } }
        SettingRow(stringResource(R.string.settings_show_numbers), { change { it.copy(showChannelNumbers = !it.showChannelNumbers) } },
            value = stringResource(if (p.showChannelNumbers) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showChannelNumbers) "●" else "○")
        SettingChoice(stringResource(R.string.settings_preview_enabled), PreviewMode.entries.toList(), p.previewMode,
            { mode -> stringResource(when (mode) {
                PreviewMode.OFF -> R.string.play_off
                PreviewMode.MANUAL -> R.string.preview_manual
                PreviewMode.AUTOMATIC -> R.string.play_auto
            }) }) { mode -> change { it.withPreviewMode(mode) } }
        if (p.previewMode == PreviewMode.AUTOMATIC)
            SettingChoice(stringResource(R.string.preview_delay), listOf(1000, 1500, 2000), p.previewDelayMs,
                { stringResource(R.string.preview_delay_value, it / 1000.0) }) { ms -> change { it.copy(previewDelayMs = ms) } }
        SettingsHeading(stringResource(R.string.settings_group_osd))
        SettingRow(stringResource(R.string.settings_osd_clock), { change { it.copy(showOsdClock = !it.showOsdClock) } },
            value = stringResource(if (p.showOsdClock) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showOsdClock) "●" else "○")
        SettingRow(stringResource(R.string.settings_osd_technical), { change { it.copy(showOsdTechnical = !it.showOsdTechnical) } },
            value = stringResource(if (p.showOsdTechnical) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showOsdTechnical) "●" else "○")
        SettingRow(stringResource(R.string.settings_osd_actions), { editingOsd = true }, Modifier.focusRequester(osdRow))
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
    }
}
