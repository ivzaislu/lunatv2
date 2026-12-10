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
import app.lunatv.core.GuidePreferences
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.GuideCacheStatus
import app.lunatv.player.data.EpgImportStage
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun GuideCacheStatus.messageRes(): Int = when (this) {
    GuideCacheStatus.READY -> R.string.guide_update_done
    GuideCacheStatus.STALE -> R.string.guide_stale
    GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
    GuideCacheStatus.UPDATING -> R.string.ui_loading
}

internal fun guideDate(value: Long?): String = value?.let {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
} ?: "—"

@Composable
internal fun GuideImportStatus(detailed: Boolean = false) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val progress by graph.epg.progress.collectAsStateWithLifecycle()
    val state = progress ?: return
    if (!detailed && state.stage in listOf(EpgImportStage.DONE, EpgImportStage.CANCELED)) return
    val stage = when (state.stage) {
        EpgImportStage.CONNECTING -> R.string.epg_stage_connect
        EpgImportStage.DOWNLOADING -> R.string.epg_stage_download
        EpgImportStage.PARSING -> R.string.epg_stage_parse
        EpgImportStage.PUBLISHING -> R.string.epg_stage_publish
        EpgImportStage.DONE -> R.string.guide_update_done
        EpgImportStage.FAILED -> R.string.ui_load_failed
        EpgImportStage.CANCELED -> R.string.epg_stage_cancel
    }
    Text(stringResource(stage), color = C.Text, style = T.MenuLabel)
    if (detailed && state.feed > 0) Text(stringResource(R.string.epg_feed_progress,
        state.feed, state.feeds, state.bytes / 1024, state.entries, state.channels),
        color = C.Secondary, style = T.MenuValue)
    if (state.stage == EpgImportStage.FAILED) Text(
        if (state.errorCode == 10) stringResource(R.string.epg_empty_result)
        else if (detailed) stringResource(R.string.epg_error_code, state.errorCode, state.httpCode)
        else stringResource(R.string.guide_stale),
        color = C.Secondary, style = T.MenuValue)
}

@Composable
internal fun GuideSettingsScreen() {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = null)
    val configuration by graph.settings.guideFeedConfiguration.collectAsStateWithLifecycle(initialValue = null)
    val feeds = configuration?.active.orEmpty()
    val catalogs by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val selections by graph.settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = emptyMap())
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    val visible = LocalSettingsPageVisible.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    val sharedBusy by graph.epg.manualBusy.collectAsStateWithLifecycle()
    var result by remember { mutableStateOf<Int?>(null) }
    var updated by remember { mutableStateOf<Long?>(null) }
    // Cache publication / configuration / completion events replace the 10s poll.
    LaunchedEffect(feeds, catalogs, selections, publication, busy, visible) {
        if (visible) updated = try { graph.epg.lastUpdated() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    fun change(update: (GuidePreferences) -> GuidePreferences) {
        scope.launch {
            try { graph.settings.updateGuide(update); result = null }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { result = R.string.source_storage_error }
        }
    }
    fun runAction(action: suspend () -> Int) {
        if (busy || sharedBusy) return
        busy = true
        result = null
        scope.launch {
            try { result = action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { result = R.string.ui_load_failed }
            finally { busy = false }
        }
    }
    val p = prefs
    if (p == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary); return }
    LaunchedEffect(Unit) { repeat(6) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsPageLink(stringResource(R.string.guide_manage_sources), Modifier.focusRequester(first),
            value = stringResource(R.string.epg_source_count, configuration?.saved?.size ?: 0)) { input ->
            GuideFeedsScreen(input)
        }
        SettingRow(stringResource(R.string.guide_auto_refresh), { change { it.copy(automaticRefresh = !it.automaticRefresh) } },
            checked = p.automaticRefresh)
        if (p.automaticRefresh)
            SettingChoice(stringResource(R.string.guide_interval), GuidePreferences.HOURS, p.refreshHours,
                { stringResource(R.string.guide_interval_hours, it) }) { hours -> change { it.copy(refreshHours = hours) } }
        SettingsPageLink(stringResource(R.string.epg_binding_manager),
            enabled = feeds.isNotEmpty() && catalogs.any { selections[it.sourceId]?.isEmpty() != true }) { input ->
            GuideBindingsScreen(input)
        }
        SettingRow(stringResource(R.string.guide_refresh), {
            runAction { graph.epg.refreshAll().messageRes() }
        }, value = updated?.let { stringResource(R.string.guide_last_update, guideDate(it)) }, enabled = !busy && !sharedBusy)
        GuideImportStatus()
        if (busy || sharedBusy) Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
        result?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
        SettingsConfirmLink(stringResource(R.string.guide_clear_cache), stringResource(R.string.guide_clear_yes),
            { runAction { graph.epg.clearCache(); R.string.guide_cache_cleared } }, enabled = !busy && !sharedBusy,
            message = stringResource(R.string.guide_clear_confirm), cancelLabel = stringResource(R.string.guide_clear_no))
    }
}
