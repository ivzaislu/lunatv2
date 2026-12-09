package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.LanImportPolicy
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.LanServerController
import app.lunatv.player.ui.components.TvQrCode
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun LanImportScreen() {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val controller = graph.lanServer
    val enabled by graph.settings.lanServerEnabled.collectAsStateWithLifecycle(initialValue = null)
    val state by controller.state.collectAsStateWithLifecycle()
    val saving by controller.saving.collectAsStateWithLifecycle()
    val saveFailed by controller.saveFailed.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(enabled != null) {
        if (enabled != null) { withFrameNanos {}; runCatching { first.requestFocus() } }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(stringResource(R.string.lan_server_enable), {
            if (!saving) controller.setEnabled(enabled != true)
        }, Modifier.focusRequester(first), checked = enabled == true, enabled = enabled != null)
        if (enabled == true) {
            when (state.status) {
                LanServerController.Status.LISTENING -> {
                    val url = state.url
                    if (url != null) {
                        Text(url, color = C.Accent, style = T.MenuSelected)
                        TvQrCode(state.pin?.let { LanImportPolicy.pairingUrl(url, it) } ?: url,
                            stringResource(R.string.lan_server_qr),
                            Modifier.align(Alignment.CenterHorizontally).size(152.dp))
                    }
                    state.pin?.let { Text(stringResource(R.string.lan_server_pin, it), color = C.Text, style = T.MenuLabel) }
                    Text(stringResource(R.string.lan_server_open), color = C.Secondary, style = T.MenuValue)
                }
                LanServerController.Status.NO_NETWORK ->
                    Text(stringResource(R.string.lan_import_no_network), color = C.Secondary, style = T.MenuValue)
                LanServerController.Status.FAILED ->
                    Text(stringResource(R.string.lan_import_failed), color = C.Text, style = T.MenuValue)
                else -> Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
            }
            Text(stringResource(R.string.lan_server_warning), color = C.Secondary, style = T.MenuHint)
        }
        if (saveFailed) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
    }
}
