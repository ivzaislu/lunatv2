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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DiagnosticsScreen(onPlayback: (app.lunatv.player.playback.PlaybackLaunch) -> Unit,
                               catalogs: List<app.lunatv.player.data.CatalogSummary>,
                               progress: app.lunatv.player.data.ImportProgress?) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val enabled by settings.diagnosticsEnabled.collectAsStateWithLifecycle(initialValue = null)
    val playback by settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsPageLink(stringResource(R.string.diag_device), Modifier.focusRequester(first)) { input ->
            DeviceDiagnosticsScreen(input)
        }
        SettingsPageLink(stringResource(R.string.diag_memory)) { input ->
            MemoryDiagnosticsScreen(input)
        }
        SettingsPageLink(stringResource(R.string.diag_playback), enabled = playback != null) { input ->
            playback?.let { PlaybackDiagnosticsScreen(it, onPlayback, input) }
        }
        SettingsPageLink(stringResource(R.string.diag_playlists)) { input ->
            PlaylistDiagnosticsScreen(catalogs, progress, input)
        }
        SettingsPageLink(stringResource(R.string.epg_diagnostics)) { input ->
            GuideMatchingScreen(input, detailed = true)
        }
        SettingsPageLink(stringResource(R.string.diag_logos)) { input ->
            LogoDiagnosticsScreen(input)
        }
        SettingsPageLink(stringResource(R.string.tmdb_stats_title)) { input ->
            TmdbDiagnosticsScreen(input)
        }
        SettingsPageLink(stringResource(R.string.diag_remote)) { input ->
            RemoteDiagnosticsScreen(input)
        }
        val current = enabled
        if (current != null) {
            SettingRow(stringResource(R.string.diagnostics_logging), {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try { settings.setDiagnosticsEnabled(!current); failed = false }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }
            }, enabled = !busy, checked = current)
            if (current) Text("adb logcat -s LunaDiagnostics:I LunaEPG:I",
                color = C.Secondary, style = T.MenuValue)
        }
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary, style = T.MenuValue)
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}
