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
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.EpgMatchingReport
import app.lunatv.player.data.EpgMatchingStats
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException

/** Full audit is explicit and off the main settings page. A changed publication
 * invalidates the displayed report without starting another full catalog scan. */
@Composable
internal fun GuideMatchingScreen(first: FocusRequester, detailed: Boolean) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val feeds by graph.settings.activeGuideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val catalogs by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val overrides by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = null)
    val selections by graph.settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = null)
    val ready = overrides != null && selections != null && feeds.isNotEmpty() && catalogs.isNotEmpty()
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    val visible = LocalSettingsPageVisible.current
    var report by remember(feeds, catalogs, overrides, selections, publication) { mutableStateOf<EpgMatchingReport?>(null) }
    var loading by remember(feeds, catalogs, overrides, selections, publication) { mutableStateOf(false) }
    var failed by remember(feeds, catalogs, overrides, selections, publication) { mutableStateOf(false) }
    var request by remember(feeds, catalogs, overrides, selections, publication) { mutableIntStateOf(0) }
    var started by remember { mutableStateOf(false) }
    var counts by remember(feeds, publication) { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(feeds, publication, visible, detailed) {
        if (visible && detailed) counts = try { graph.epg.globalCounts() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    // Selecting "Check channel matching" starts the first check. Diagnostics
    // only starts a scan when the user explicitly presses the check action.
    LaunchedEffect(ready, visible) {
        if (!detailed && !started && visible && ready) {
            started = true
            request++
        }
    }
    LaunchedEffect(request, feeds, catalogs, overrides, selections, publication, visible) {
        if (request == 0 || !visible || !ready) return@LaunchedEffect
        loading = true
        failed = false
        report = null
        try { report = graph.epg.matchingStats() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(stringResource(R.string.epg_check_matching), { request++ },
            Modifier.focusRequester(first), enabled = !loading && ready)
        if (detailed) {
            Text(stringResource(R.string.epg_source_count, feeds.size), color = C.Secondary, style = T.MenuValue)
            counts?.let { Text(stringResource(R.string.epg_cached_counts, it.first, it.second),
                color = C.Secondary, style = T.MenuValue) }
            GuideImportStatus(detailed = true)
        }
        if (loading) Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
        else if (failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, style = T.MenuValue)
        else if (request > 0 && report == null) Text(stringResource(R.string.epg_no_published_cache),
            color = C.Secondary, style = T.MenuValue)
        report?.let { result ->
            val all = result.playlists.fold(EpgMatchingStats()) { acc, item -> acc + item.stats }
            Text(stringResource(R.string.epg_matching_summary, all.matched, all.total, all.unmatched), color = C.Text, style = T.MenuLabel)
            if (detailed) {
                Text(stringResource(R.string.epg_matching_details, all.exact + all.foldedId, all.name, all.manual,
                    all.ambiguous, all.invalidManual), color = C.Secondary, style = T.MenuValue)
                Text(stringResource(R.string.epg_matching_extended, all.withId, all.relaxed), color = C.Secondary, style = T.MenuValue)
                Text(stringResource(R.string.epg_matching_id_alias, all.textualId, all.idAlias), color = C.Secondary, style = T.MenuValue)
                Text(stringResource(R.string.epg_matching_current, all.withProgramme), color = C.Secondary, style = T.MenuValue)
                Text(stringResource(R.string.epg_actual_range, guideDate(result.coverage.firstMs), guideDate(result.coverage.lastMs)),
                    color = C.Secondary, style = T.MenuValue)
                if (all.examples.isNotEmpty()) Text(stringResource(R.string.epg_unmatched_examples, all.examples.joinToString(" · ")),
                    color = C.Secondary, style = T.MenuValue)
            }
            result.playlists.forEach { item ->
                Text(item.source.name + ": " + stringResource(R.string.epg_matching_summary, item.stats.matched,
                    item.stats.total, item.stats.unmatched), color = C.Secondary, style = T.MenuValue)
            }
        }
    }
    LaunchedEffect(ready, loading) {
        if (ready && !loading) {
            withFrameNanos {}
            runCatching { first.requestFocus() }
        }
    }
}
