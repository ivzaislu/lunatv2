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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DiagnosticsScreen() {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val enabled by settings.diagnosticsEnabled.collectAsStateWithLifecycle(initialValue = null)
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                value = stringResource(if (current) R.string.source_enabled else R.string.source_disabled),
                symbol = if (current) "●" else "○")
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
        }
        Text(stringResource(R.string.diagnostics_hint), color = C.Secondary, fontSize = 13.sp)
        Text("adb logcat -s LunaDiagnostics:I", color = C.Text, fontSize = 12.sp)
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
    }
}
