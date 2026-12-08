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
import app.lunatv.player.data.TmdbAttribution
import app.lunatv.player.data.TmdbLanguage
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.sources.Field
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TmdbSettingsScreen() {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb
    val current by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val prefs = current
    if (prefs == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary); return }
    // Never use rememberSaveable or populate the input from the stored token.
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
    }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = false
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.tmdb_settings_hint), color = C.Secondary, fontSize = 14.sp)
        Text(stringResource(if (prefs.hasToken) R.string.tmdb_token_saved else R.string.tmdb_token_missing),
            color = C.Text, fontSize = 14.sp)
        Field(stringResource(R.string.tmdb_token), token, { token = it.take(8192) }, Modifier.focusRequester(first), secret = true, enabled = !busy)
        TvButton(stringResource(R.string.tmdb_save_token), {
            val value = token
            run { settings.saveToken(value); token = "" }
        }, enabled = !busy && token.isNotBlank())
        TvButton(stringResource(R.string.tmdb_remove_token), {
            run { settings.clearToken(); token = "" }
        }, enabled = !busy && prefs.hasToken)
        SettingRow(stringResource(R.string.tmdb_language), {
            val choices = TmdbLanguage.entries
            run { settings.setLanguage(choices[(prefs.language.ordinal + 1) % choices.size]) }
        }, value = stringResource(when (prefs.language) {
            TmdbLanguage.SYSTEM -> R.string.tmdb_language_system
            TmdbLanguage.RU -> R.string.tmdb_language_ru
            TmdbLanguage.DE -> R.string.tmdb_language_de
            TmdbLanguage.EN -> R.string.tmdb_language_en
        }), enabled = !busy)
        TvButton(stringResource(if (prefs.active) R.string.tmdb_disable else R.string.tmdb_enable),
            { run { settings.setEnabled(!prefs.active) } },
            enabled = !busy && prefs.hasToken && TmdbAttribution.ready)
        if (!TmdbAttribution.ready) Text(stringResource(R.string.tmdb_attribution_pending), color = C.Secondary, fontSize = 13.sp)
        Text(stringResource(R.string.tmdb_attribution_notice), color = C.Secondary, fontSize = 13.sp)
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text)
    }
}
