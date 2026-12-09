package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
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
import app.lunatv.core.TmdbMetadataRepository
import app.lunatv.core.TmdbStatus
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.messageRes
import app.lunatv.player.ui.sources.Field
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun TmdbSettingsScreen() {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb
    val current by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val status by settings.connectionStatus.collectAsStateWithLifecycle()
    val prefs = current
    if (prefs == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue); return }
    // Write-only: never restore a decrypted key into a text field or saved state.
    var token by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        settings.ensureConnection()
        repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Field("API-key", token, { value ->
            token = value
            settings.submitKey(value)
        }, Modifier.focusRequester(first), secret = true)
        val incomplete = token.isNotBlank() && !TmdbMetadataRepository.isCompleteCredential(token.trim())
        val label = when {
            incomplete -> R.string.tmdb_incomplete_key
            else -> status.messageRes()
        }
        Text(stringResource(label),
            color = if (!incomplete && status == TmdbStatus.CONNECTED) C.Accent else C.Text, style = T.MenuLabel)
        if (prefs.hasToken && token.isBlank())
            Text(stringResource(R.string.tmdb_token_saved), color = C.Secondary, style = T.MenuValue)
    }
}
