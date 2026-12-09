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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.TmdbMetadataRepository
import app.lunatv.core.TmdbStatus
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.TmdbLanguage
import app.lunatv.player.data.messageRes
import app.lunatv.player.ui.components.TvEditableField
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun TmdbLanguage.label(): Int = when (this) {
    TmdbLanguage.SYSTEM -> R.string.playlist_auto
    TmdbLanguage.RU -> R.string.tmdb_language_ru
    TmdbLanguage.DE -> R.string.tmdb_language_de
    TmdbLanguage.EN -> R.string.tmdb_language_en
}

@Composable
internal fun TmdbSettingsScreen() {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb
    val current by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val status by settings.connectionStatus.collectAsStateWithLifecycle()
    val prefs = current
    if (prefs == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    val scope = rememberCoroutineScope()
    val toggleFocus = remember { FocusRequester() }
    val keyFocus = remember { FocusRequester() }
    val visible = LocalSettingsPageVisible.current
    // Restore the initiating row after asynchronous validation or a saved-state change.
    var restoreTarget by remember { mutableStateOf(if (prefs.hasToken) "toggle" else "key") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var incomplete by remember { mutableStateOf(false) }
    val checking = status == TmdbStatus.CHECKING
    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        incomplete = false
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { settings.ensureConnection() }
    LaunchedEffect(visible, busy, checking, restoreTarget, prefs.hasToken) {
        if (!visible || busy || checking || restoreTarget.isEmpty()) return@LaunchedEffect
        val requester = if (restoreTarget == "toggle" && prefs.hasToken) toggleFocus else keyFocus
        repeat(10) {
            withFrameNanos {}
            if (runCatching { val result: Any? = requester.requestFocus(); result != false }.getOrDefault(false)) {
                restoreTarget = ""
                return@LaunchedEffect
            }
        }
        restoreTarget = ""
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(stringResource(R.string.tmdb_enable), {
            restoreTarget = "toggle"
            change {
                settings.setEnabled(!prefs.enabled)
                if (!prefs.enabled) settings.ensureConnection()
            }
        }, Modifier.focusRequester(toggleFocus),
            checked = prefs.enabled, enabled = prefs.hasToken && !busy && !checking)
        // The stored key remains write-only. A masked placeholder is not a
        // decrypted value, and OK starts with an empty replacement field.
        TvEditableField(stringResource(R.string.tmdb_api_key), "", { raw ->
            val value = raw.trim()
            incomplete = !TmdbMetadataRepository.isCompleteCredential(value)
            failed = false
            if (!incomplete) {
                restoreTarget = "key"
                settings.submitKey(value)
            }
        }, Modifier.focusRequester(keyFocus),
            secret = true, enabled = !busy && !checking,
            placeholder = if (prefs.hasToken) "••••••••" else stringResource(R.string.playlist_not_set))
        Text(stringResource(when {
            failed -> R.string.tmdb_storage_error
            incomplete -> R.string.tmdb_incomplete_key
            else -> status.messageRes()
        }), color = if (!failed && !incomplete && status == TmdbStatus.CONNECTED) C.Accent else C.Secondary,
            style = T.MenuValue)
        if (prefs.hasToken) {
            if (prefs.enabled) {
                SettingChoice(stringResource(R.string.tmdb_language),
                    if (checking) emptyList() else TmdbLanguage.entries, prefs.language,
                    { stringResource(it.label()) }) { value ->
                    if (!checking) change { settings.setLanguage(value) }
                }
            }
            SettingsConfirmLink(stringResource(R.string.tmdb_remove_token), stringResource(R.string.tmdb_remove_token),
                { restoreTarget = "key"; change { settings.clearToken() } }, enabled = !busy && !checking,
                message = stringResource(R.string.tmdb_remove_confirm))
        }
    }
}
