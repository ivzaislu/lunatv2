package app.lunatv.player.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.PlaylistListing
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.EpgChannelChoice
import app.lunatv.player.data.EpgBindingIssue
import app.lunatv.player.data.statusRes
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.sources.Field
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun GuideMappingDialog(row: PlaylistListing, onClose: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(.8f).fillMaxHeight(.85f).background(C.Background).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.guide_mapping_title), color = C.Text, fontSize = 21.sp)
            GuideMappingContent(row, compact = false, onBusy = { busy = it }, onClose = onClose)
        }
    }
}

/** Same binding logic in the Live TV dialog and in the settings page.
 * The settings route never opens an additional window. */
@Composable
internal fun GuideMappingContent(row: PlaylistListing, compact: Boolean = true,
                                 onBusy: (Boolean) -> Unit = {}, onClose: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val mappings by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val feeds by graph.settings.activeGuideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val selections by graph.settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = emptyMap())
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var query by remember(row.ref) { mutableStateOf(app.lunatv.core.GuideChannelNames.searchHint(row.title)) }
    var choices by remember(row.ref, query, feeds, publication, selections) { mutableStateOf<List<EpgChannelChoice>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val current = mappings[row.ref.stableId]
    var metadata by remember(row.ref, feeds, selections) { mutableStateOf<Pair<String?, List<String>>?>(null) }
    var status by remember(row.ref, feeds, selections, publication, current) { mutableStateOf<EpgBindingIssue?>(null) }
    LaunchedEffect(row.ref, feeds, selections, publication, current) {
        status = try { graph.epg.bindingStatus(row) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    LaunchedEffect(row.ref, feeds, selections) {
        metadata = try { graph.epg.channelMetadata(row.ref) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    LaunchedEffect(row.ref, query, feeds, publication, selections) {
        delay(200)
        try { choices = graph.epg.searchChannels(query, row.ref); failed = false }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { choices = emptyList(); failed = true }
    }
    fun assign(id: String?) {
        if (busy) return
        busy = true
        onBusy(true)
        scope.launch {
            try {
                graph.settings.setGuideMapping(row.ref.stableId, id)
                onClose()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false; onBusy(false) }
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (compact) D.MenuRowGap else 6.dp)) {
            if (compact) Text(row.title, color = C.Accent, style = T.MenuSelected)
            else Text(row.title, color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            metadata?.let { info ->
                Text("tvg-id: " + (info.first?.take(160) ?: "—"), color = C.Secondary, fontSize = 12.sp)
                Text("tvg-name / title: " + info.second.distinct().joinToString(" · ").take(240), color = C.Secondary, fontSize = 12.sp)
            }
            status?.let { issue ->
                Text(stringResource(issue.statusRes()) + " · " + (issue.match.id?.take(120) ?: "—"),
                    color = C.Secondary, fontSize = 12.sp)
            }
            if (current != null) Text(stringResource(R.string.guide_mapping_selected, current.take(120)), color = C.Secondary, fontSize = 12.sp)
            if (feeds.isEmpty()) Text(stringResource(R.string.guide_mapping_need_global), color = C.Secondary, fontSize = 13.sp)
            Field(stringResource(R.string.guide_mapping_search), query, { query = it.take(512) },
                Modifier.focusRequester(first), enabled = !busy)
            SettingRow(stringResource(R.string.guide_mapping_auto), { assign(null) }, enabled = !busy)
            val list = choices
            if (failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary)
            if (list == null) Text(stringResource(R.string.ui_loading), color = C.Secondary)
            else if (list.isEmpty()) Text(stringResource(R.string.guide_mapping_empty), color = C.Secondary, fontSize = 13.sp)
            else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.channelId }) { choice ->
                    SettingRow(choice.label.take(160), { assign(choice.channelId) },
                        value = choice.channelId.take(160), selected = current == choice.channelId, enabled = !busy)
                }
            }
            if (!compact) SettingRow(stringResource(R.string.guide_clear_no), onClose, enabled = !busy)
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    }
}
