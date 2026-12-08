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
import app.lunatv.core.GuidePreferences
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.GuideCacheStatus
import app.lunatv.player.data.EpgImportStage
import app.lunatv.player.data.EpgMatchingReport
import app.lunatv.player.data.EpgMatchingStats
import app.lunatv.player.ui.theme.LunaColors as C
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun GuideSettingsScreen() {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = null)
    val feeds by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val progress by graph.epg.progress.collectAsStateWithLifecycle()
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    var counts by remember(feeds) { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(feeds, publication) {
        counts = try { graph.epg.globalCounts() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    val catalogs by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val overrides by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    var matching by remember(feeds, publication, catalogs, overrides) { mutableStateOf<EpgMatchingReport?>(null) }
    var matchingLoading by remember(feeds, publication, catalogs, overrides) { mutableStateOf(false) }
    var matchingFailed by remember(feeds, publication, catalogs, overrides) { mutableStateOf(false) }
    // A publication invalidates the displayed report; do not launch another expensive
    // audit automatically while the previous generation is being retired.
    var matchingRequest by remember(feeds, publication, catalogs, overrides) { mutableIntStateOf(0) }
    LaunchedEffect(feeds, publication, catalogs, overrides, matchingRequest) {
        if (matchingRequest == 0 || feeds.isEmpty()) return@LaunchedEffect
        matchingLoading = true
        matchingFailed = false
        try { matching = graph.epg.matchingStats() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { matchingFailed = true }
        finally { matchingLoading = false }
    }
    var editingFeeds by remember { mutableStateOf(false) }
    var editingBindings by remember { mutableStateOf(false) }
    if (editingBindings) { GuideBindingsScreen(onBack = { editingBindings = false }); return }
    if (editingFeeds) { GuideFeedsScreen(onBack = { editingFeeds = false }); return }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Int?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val clearRow = remember { FocusRequester() }
    val cancelRow = remember { FocusRequester() }
    var restoreClear by remember { mutableStateOf(false) }
    var updated by remember(feeds) { mutableStateOf<Long?>(null) }
    LaunchedEffect(feeds, busy, publication) {
        while (true) {
            updated = try { graph.epg.lastUpdated() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            delay(10_000)
        }
    }
    fun change(update: (GuidePreferences) -> GuidePreferences) {
        scope.launch {
            try { graph.settings.updateGuide(update); result = null }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { result = R.string.source_storage_error }
        }
    }
    fun runAction(action: suspend () -> Int) {
        if (busy) return
        busy = true
        result = null
        scope.launch {
            try { result = action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { result = R.string.ui_load_failed }
            finally { busy = false }
        }
    }
    fun closeConfirm() { confirmClear = false; restoreClear = true }
    SettingsLocalBack(confirmClear, ::closeConfirm)
    LaunchedEffect(confirmClear, restoreClear, busy) {
        if (confirmClear) { withFrameNanos {}; runCatching { cancelRow.requestFocus() } }
        else if (restoreClear && !busy) { withFrameNanos {}; runCatching { clearRow.requestFocus() }; restoreClear = false }
    }
    val p = prefs
    if (p == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary); return }
    LaunchedEffect(Unit) { repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsHeading(stringResource(R.string.settings_guide))
        SettingRow(stringResource(R.string.guide_manage_sources), { editingFeeds = true },
            Modifier.focusRequester(first), hint = stringResource(R.string.guide_manage_sources_hint))
        SettingRow(stringResource(R.string.guide_auto_refresh), { change { it.copy(automaticRefresh = !it.automaticRefresh) } },
            value = stringResource(if (p.automaticRefresh) R.string.source_enabled else R.string.source_disabled),
            hint = stringResource(R.string.guide_auto_hint), symbol = if (p.automaticRefresh) "●" else "○")
        SettingChoice(stringResource(R.string.guide_interval), GuidePreferences.HOURS, p.refreshHours,
            { stringResource(R.string.guide_interval_hours, it) }) { hours -> change { it.copy(refreshHours = hours) } }
        SettingRow(stringResource(R.string.guide_show_now_next), { change { it.copy(showNowNext = !it.showNowNext) } },
            value = stringResource(if (p.showNowNext) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showNowNext) "●" else "○")
        SettingRow(stringResource(R.string.guide_show_progress), { change { it.copy(showProgress = !it.showProgress) } },
            value = stringResource(if (p.showProgress) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.showProgress) "●" else "○", enabled = p.showNowNext)
        SettingsHeading(stringResource(R.string.guide_manage_sources))
        Text(stringResource(R.string.epg_source_count, feeds.size), color = C.Secondary, fontSize = 12.sp)
        if (feeds.isNotEmpty()) Text(stringResource(R.string.epg_cached_counts,
            counts?.first ?: 0L, counts?.second ?: 0), color = C.Secondary, fontSize = 12.sp)
        if (feeds.isNotEmpty()) {
            SettingRow(stringResource(R.string.epg_binding_manager), { editingBindings = true },
                enabled = catalogs.isNotEmpty(), hint = stringResource(R.string.epg_binding_manager_hint))
            SettingRow(stringResource(R.string.epg_check_matching), { matchingRequest++ }, enabled = !matchingLoading)
            if (matchingLoading) Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 12.sp)
            else if (matchingFailed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 12.sp)
            else if (matchingRequest > 0 && matching == null)
                Text(stringResource(R.string.epg_no_published_cache), color = C.Secondary, fontSize = 12.sp)
            matching?.let { report ->
                val all = report.playlists.fold(EpgMatchingStats()) { acc, item -> acc + item.stats }
                Text(stringResource(R.string.epg_matching_summary, all.matched, all.total, all.unmatched), color = C.Text, fontSize = 14.sp)
                Text(stringResource(R.string.epg_matching_details, all.exact + all.foldedId, all.name, all.manual,
                    all.ambiguous, all.invalidManual), color = C.Secondary, fontSize = 12.sp)
                Text(stringResource(R.string.epg_matching_extended, all.withId, all.relaxed), color = C.Secondary, fontSize = 12.sp)
                Text(stringResource(R.string.epg_matching_id_alias, all.textualId, all.idAlias), color = C.Secondary, fontSize = 12.sp)
                Text(stringResource(R.string.epg_matching_current, all.withProgramme), color = C.Secondary, fontSize = 12.sp)
                val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                Text(stringResource(R.string.epg_actual_range, report.coverage.firstMs?.let { format.format(Date(it)) } ?: "—",
                    report.coverage.lastMs?.let { format.format(Date(it)) } ?: "—"), color = C.Secondary, fontSize = 12.sp)
                if (all.examples.isNotEmpty()) Text(stringResource(R.string.epg_unmatched_examples, all.examples.joinToString(" · ")), color = C.Secondary, fontSize = 12.sp)
                report.playlists.forEach { item ->
                    Text(item.source.name + ": " + stringResource(R.string.epg_matching_summary,
                        item.stats.matched, item.stats.total, item.stats.unmatched), color = C.Secondary, fontSize = 12.sp)
                }
            }
        }
        progress?.let { state ->
            val stage = when (state.stage) {
                EpgImportStage.CONNECTING -> R.string.epg_stage_connect
                EpgImportStage.DOWNLOADING -> R.string.epg_stage_download
                EpgImportStage.PARSING -> R.string.epg_stage_parse
                EpgImportStage.PUBLISHING -> R.string.epg_stage_publish
                EpgImportStage.DONE -> R.string.guide_update_done
                EpgImportStage.FAILED -> R.string.ui_load_failed
                EpgImportStage.CANCELED -> R.string.epg_stage_cancel
            }
            Text(stringResource(stage), color = C.Text, fontSize = 14.sp)
            if (state.feed > 0) {
                Text(stringResource(R.string.epg_feed_progress, state.feed, state.feeds,
                    state.bytes / 1024, state.entries, state.channels), color = C.Secondary, fontSize = 12.sp)
            }
            if (state.stage == EpgImportStage.FAILED) Text(
                if (state.errorCode == 10) stringResource(R.string.epg_empty_result)
                else stringResource(R.string.epg_error_code, state.errorCode, state.httpCode),
                color = C.Secondary, fontSize = 12.sp)
        }
        run {
            val date = updated?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
            Text(stringResource(R.string.guide_last_update, date ?: "—"), color = C.Secondary, fontSize = 12.sp)
            SettingRow(stringResource(R.string.guide_refresh), {
                runAction {
                    when (graph.epg.refreshAll()) {
                        GuideCacheStatus.READY -> R.string.guide_update_done
                        GuideCacheStatus.STALE -> R.string.guide_stale
                        GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
                        GuideCacheStatus.UPDATING -> R.string.ui_loading
                    }
                }
            }, enabled = !busy)
            SettingRow(stringResource(R.string.guide_clear_cache), { confirmClear = true },
                Modifier.focusRequester(clearRow), enabled = !busy && !confirmClear)
            if (confirmClear) {
                Text(stringResource(R.string.guide_clear_confirm), color = C.Secondary, fontSize = 12.sp)
                SettingRow(stringResource(R.string.guide_clear_yes), {
                    closeConfirm()
                    runAction { graph.epg.clearCache(); R.string.guide_cache_cleared }
                }, enabled = !busy)
                SettingRow(stringResource(R.string.guide_clear_no), ::closeConfirm, Modifier.focusRequester(cancelRow))
            }
        }
        if (busy) Text(stringResource(R.string.ui_loading), color = C.Secondary)
        result?.let { Text(stringResource(it), color = C.Secondary, fontSize = 13.sp) }
    }
}
