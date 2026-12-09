package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import app.lunatv.core.SourceKind
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.TmdbSourceStats
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun TmdbDiagnosticsScreen(first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val saved by graph.sources.sources.collectAsStateWithLifecycle(initialValue = null)
    val sources = saved?.filter {
        it.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && (it.loadMovies || it.loadSeries)
    }
    if (sources == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    if (sources.isEmpty()) {
        Text(stringResource(R.string.tmdb_no_sources), color = C.Secondary, style = T.MenuValue)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        itemsIndexed(sources, key = { _, source -> source.id }) { index, source ->
            SettingsPageLink(source.name, Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier)) { input ->
                TmdbSourceDiagnostics(source.id, input)
            }
        }
    }
    LaunchedEffect(sources.first().id) {
        repeat(6) {
            withFrameNanos {}
            if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false))
                return@LaunchedEffect
        }
    }
}

@Composable
private fun TmdbSourceDiagnostics(sourceId: String, first: FocusRequester) {
    val diagnostics = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb.diagnostics
    val all by diagnostics.sources.collectAsStateWithLifecycle()
    val stats = all[sourceId] ?: TmdbSourceStats()
    val rows = listOf(
        R.string.tmdb_stats_lookups to stats.lookups,
        R.string.tmdb_stats_found to stats.found,
        R.string.tmdb_stats_no_match to stats.noMatch,
        R.string.tmdb_stats_no_id to stats.noId,
        R.string.tmdb_stats_http to stats.http,
        R.string.tmdb_stats_cache to stats.cacheHits,
        R.string.tmdb_stats_errors to stats.errors,
        R.string.tmdb_stats_seasons to stats.seasonLookups,
        R.string.tmdb_stats_seasons_found to stats.seasonsFound,
        R.string.tmdb_stats_fields to stats.fieldsApplied,
        R.string.tmdb_stats_fallbacks to stats.artworkFallbacks
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(stringResource(R.string.tmdb_stats_reset), { diagnostics.reset(sourceId) },
            Modifier.focusRequester(first))
        rows.forEach { (label, count) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = D.PanelPadding),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(label), Modifier.weight(1f), color = C.Secondary, style = T.MenuValue)
                Text(count.toString(), color = C.Text, style = T.MenuLabel)
            }
        }
        Text(stringResource(R.string.tmdb_stats_hint), color = C.Secondary, style = T.MenuValue)
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}
