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
import app.lunatv.player.ui.theme.LunaColors as C
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun GuideSettingsScreen(onPlaylists: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = null)
    val sources by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    var editingFeeds by remember { mutableStateOf(false) }
    if (editingFeeds) { GuideFeedsScreen(onPlaylists = onPlaylists, onBack = { editingFeeds = false }); return }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = sources.firstOrNull { it.sourceId == selectedId } ?: sources.firstOrNull()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Int?>(null) }
    var clearSourceId by remember { mutableStateOf<String?>(null) }
    val confirmClear = clearSourceId != null && clearSourceId == selected?.sourceId
    val clearRow = remember { FocusRequester() }
    val cancelRow = remember { FocusRequester() }
    var restoreClear by remember { mutableStateOf(false) }
    var updated by remember(selected) { mutableStateOf<Long?>(null) }
    LaunchedEffect(selected, busy) {
        while (true) {
            updated = if (selected == null) null else try { graph.epg.lastUpdated(selected) }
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
    fun closeConfirm() { clearSourceId = null; restoreClear = true }
    SettingsLocalBack(confirmClear, ::closeConfirm)
    LaunchedEffect(selected?.sourceId) {
        if (clearSourceId != null && clearSourceId != selected?.sourceId) clearSourceId = null
    }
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
        SettingsHeading(stringResource(R.string.playlists))
        if (selected != null) {
            if (sources.size > 1 && !busy) {
                SettingChoice(stringResource(R.string.guide_select_source), sources, selected, { it.name }) {
                    selectedId = it.sourceId; result = null
                }
            } else Text(selected.name, color = C.Text, fontSize = 14.sp)
            val date = updated?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
            Text(stringResource(R.string.guide_last_update, date ?: "—"), color = C.Secondary, fontSize = 12.sp)
            SettingRow(stringResource(R.string.guide_refresh), {
                runAction {
                    when (graph.epg.refresh(selected)) {
                        GuideCacheStatus.READY -> R.string.guide_update_done
                        GuideCacheStatus.STALE -> R.string.guide_stale
                        GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
                        GuideCacheStatus.UPDATING -> R.string.ui_loading
                    }
                }
            }, enabled = !busy)
            SettingRow(stringResource(R.string.guide_clear_cache), { clearSourceId = selected.sourceId },
                Modifier.focusRequester(clearRow), enabled = !busy && !confirmClear)
            if (confirmClear) {
                Text(stringResource(R.string.guide_clear_confirm), color = C.Secondary, fontSize = 12.sp)
                SettingRow(stringResource(R.string.guide_clear_yes), {
                    val target = clearSourceId
                    closeConfirm()
                    if (target != null && target == selected.sourceId)
                        runAction { graph.epg.clearCache(target); R.string.guide_cache_cleared }
                }, enabled = !busy)
                SettingRow(stringResource(R.string.guide_clear_no), ::closeConfirm, Modifier.focusRequester(cancelRow))
            }
        } else Text(stringResource(R.string.guide_no_catalog), color = C.Secondary, fontSize = 12.sp)
        if (busy) Text(stringResource(R.string.ui_loading), color = C.Secondary)
        result?.let { Text(stringResource(it), color = C.Secondary, fontSize = 13.sp) }
    }
}
