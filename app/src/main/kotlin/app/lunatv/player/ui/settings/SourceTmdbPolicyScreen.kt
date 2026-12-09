package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun TmdbField.label(): Int = when (this) {
    TmdbField.TITLE -> R.string.tmdb_field_title
    TmdbField.POSTER -> R.string.tmdb_field_poster
    TmdbField.BACKDROP -> R.string.tmdb_field_backdrop
    TmdbField.OVERVIEW -> R.string.tmdb_field_overview
    TmdbField.RATING -> R.string.tmdb_field_rating
    TmdbField.YEAR -> R.string.ui_year
    TmdbField.GENRES -> R.string.tmdb_field_genres
    TmdbField.RUNTIME -> R.string.tmdb_field_runtime
    TmdbField.CAST -> R.string.ui_cast
    TmdbField.DIRECTORS -> R.string.tmdb_field_directors
    TmdbField.TRAILER -> R.string.vod_trailer
    TmdbField.EPISODE_STILL -> R.string.tmdb_field_episode_still
}

private fun TmdbFieldMode.label(): Int = when (this) {
    TmdbFieldMode.PROVIDER -> R.string.tmdb_mode_provider
    TmdbFieldMode.MISSING -> R.string.tmdb_mode_missing
    TmdbFieldMode.PREFER -> R.string.tmdb_mode_prefer
}

@Composable
internal fun SourceTmdbPolicyScreen(source: Source, onBack: () -> Unit) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb
    val policies by settings.sourcePolicies.collectAsStateWithLifecycle(initialValue = null)
    val prefs by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val current = policies?.get(source.id) ?: TmdbEnrichmentPolicy()
    val first = remember(source.id) { FocusRequester() }
    val scope = rememberCoroutineScope()
    var failed by remember(source.id) { mutableStateOf(false) }
    fun update(change: (TmdbEnrichmentPolicy) -> TmdbEnrichmentPolicy) {
        scope.launch {
            try { settings.updateSourcePolicy(source.id, change); failed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
    }
    SettingsLocalBack(true, onBack)
    val loaded = policies != null
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                Text(source.name, color = C.Text, style = T.MenuValue)
                SettingRow(stringResource(R.string.tmdb_enable), { update { it.copy(enabled = !it.enabled) } },
                    Modifier.focusRequester(first),
                    checked = current.enabled, enabled = loaded)
                if (prefs?.hasToken == false) Text(stringResource(R.string.tmdb_source_key_hint),
                    color = C.Secondary, style = T.MenuValue)
                else if (prefs?.enabled == false) Text(stringResource(R.string.tmdb_status_disabled),
                    color = C.Secondary, style = T.MenuValue)
                if (failed) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
            }
        }
        if (current.enabled && loaded) {
            items(TmdbField.entries.filter { it != TmdbField.EPISODE_STILL || source.loadSeries }, key = { it.name }) { field ->
                SettingChoice(stringResource(field.label()), TmdbFieldMode.entries, current.configuredMode(field),
                    title = { stringResource(it.label()) }) { mode ->
                    update { old -> old.copy(modes = old.modes + (field to mode)) }
                }
            }
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    SettingsConfirmLink(stringResource(R.string.tmdb_reset_policy), stringResource(R.string.tmdb_reset_policy),
                        { update { TmdbEnrichmentPolicy() } }, message = stringResource(R.string.tmdb_reset_policy_confirm))
                }
            }
        }
    }
    LaunchedEffect(loaded, source.id) {
        if (loaded) repeat(10) {
            withFrameNanos {}
            if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false))
                return@LaunchedEffect
        }
    }
}
