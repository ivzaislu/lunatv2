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
internal fun DiagnosticsScreen(onPlayback: (app.lunatv.player.playback.PlaybackLaunch) -> Unit) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val enabled by settings.diagnosticsEnabled.collectAsStateWithLifecycle(initialValue = null)
    val playback by settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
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
            }, Modifier.focusRequester(first), enabled = !busy,
                checked = current)
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
        }
        val ffmpegVersion = remember { app.lunatv.player.playback.FfmpegAudioSupport.version() }
        Text("FFmpeg: " + (ffmpegVersion ?: stringResource(R.string.decoder_unavailable)),
            color = C.Secondary, style = T.MenuValue)
        playback?.let { prefs ->
            SettingsPageLink(stringResource(R.string.test_playback)) { first ->
                val navigator = LocalSettingsPages.current
                PlaybackTestScreen(prefs, onPlayback, first = first) { navigator.pop() }
            }
        }
        SettingsPageLink(stringResource(R.string.epg_diagnostics)) { input ->
            GuideMatchingScreen(input, detailed = true)
        }
        SettingsPageLink(stringResource(R.string.tmdb_stats_title)) { input ->
            TmdbDiagnosticsScreen(input)
        }
        Text(stringResource(R.string.diagnostics_hint), color = C.Secondary, style = T.MenuValue)
        Text("adb logcat -s LunaDiagnostics:I", color = C.Text, style = T.MenuValue)
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
    }
}
