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
import app.lunatv.player.data.TmdbSourceStats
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
    val stats by settings.diagnostics.sources.collectAsStateWithLifecycle()
    val diagnostics = stats[source.id] ?: TmdbSourceStats()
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
                Text(source.name, color = C.Text, style = T.PanelTitle)
                Text(stringResource(R.string.tmdb_source_hint), color = C.Secondary, style = T.MenuValue)
                if (prefs?.active != true) Text(stringResource(R.string.tmdb_source_key_hint), color = C.Secondary, style = T.MenuValue)
                SettingRow(stringResource(R.string.tmdb_enable), { update { it.copy(enabled = !it.enabled) } },
                    Modifier.focusRequester(first),
                    checked = current.enabled, enabled = loaded)
                if (failed) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
            }
        }
        if (current.enabled && loaded) {
            items(TmdbField.entries, key = { it.name }) { field ->
                SettingChoice(stringResource(field.label()), TmdbFieldMode.entries, current.configuredMode(field),
                    title = { stringResource(it.label()) }) { mode ->
                    update { old -> old.copy(modes = old.modes + (field to mode)) }
                }
            }
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    SettingRow(stringResource(R.string.tmdb_reset_policy), { update { TmdbEnrichmentPolicy() } })
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                SettingsHeading(stringResource(R.string.tmdb_stats_title))
                Text(stringResource(R.string.tmdb_stats_hint), color = C.Secondary, style = T.MenuValue)
                val rows = listOf(
                    R.string.tmdb_stats_lookups to diagnostics.lookups,
                    R.string.tmdb_stats_found to diagnostics.found,
                    R.string.tmdb_stats_no_match to diagnostics.noMatch,
                    R.string.tmdb_stats_no_id to diagnostics.noId,
                    R.string.tmdb_stats_http to diagnostics.http,
                    R.string.tmdb_stats_cache to diagnostics.cacheHits,
                    R.string.tmdb_stats_errors to diagnostics.errors,
                    R.string.tmdb_stats_seasons to diagnostics.seasonLookups,
                    R.string.tmdb_stats_seasons_found to diagnostics.seasonsFound,
                    R.string.tmdb_stats_fields to diagnostics.fieldsApplied,
                    R.string.tmdb_stats_fallbacks to diagnostics.artworkFallbacks)
                rows.forEach { (label, count) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(label), color = C.Secondary, style = T.MenuValue)
                        Text(count.toString(), color = C.Text, style = T.MenuLabel)
                    }
                }
                SettingRow(stringResource(R.string.tmdb_stats_reset), { settings.diagnostics.reset(source.id) })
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
