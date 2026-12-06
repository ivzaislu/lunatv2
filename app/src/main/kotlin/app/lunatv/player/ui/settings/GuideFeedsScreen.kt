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
import app.lunatv.core.GuideFeeds
import app.lunatv.core.SourceKind
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.GuideFeedConfiguration
import app.lunatv.player.ui.sources.Field
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun GuideFeedsScreen(onPlaylists: () -> Unit, onBack: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val all by graph.sources.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val published by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val saved by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyMap())
    val sources = all.filter { it.kind == SourceKind.M3U }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = sources.firstOrNull { it.id == selectedId } ?: sources.firstOrNull()
    val id = selected?.id
    val scope = rememberCoroutineScope()
    var config by remember(id, saved[id], published) { mutableStateOf<GuideFeedConfiguration?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editor by remember(id) { mutableStateOf<Int?>(null) }
    var draft by remember(id) { mutableStateOf("") }
    var message by remember(id) { mutableStateOf<Int?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }
    SettingsLocalBack(true) { if (editor != null) editor = null else if (!busy) onBack() }
    LaunchedEffect(id, saved[id], published, revision) {
        config = null
        failed = false
        if (id != null) {
            try { config = graph.epg.configuration(id) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
    }
    LaunchedEffect(id, editor, config != null, busy) {
        if (!busy) {
            withFrameNanos {}
            runCatching { (if (editor != null) inputFocus else first).requestFocus() }
        }
    }
    fun save(urls: List<String>?) {
        val target = id ?: return
        if (busy) return
        val valid = try { urls?.let(GuideFeeds::validate) }
        catch (_: IllegalArgumentException) { message = R.string.guide_feed_invalid; return }
        busy = true
        message = null
        scope.launch {
            try {
                graph.settings.setGuideFeeds(target, valid)
                editor = null
                revision++
                message = R.string.guide_feed_saved
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.source_storage_error }
            finally { busy = false }
        }
    }
    // When adopting manual mode, keep the old explicit override but not header URLs.
    val data = config
    val manual = data?.manual ?: data?.legacy?.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsHeading(stringResource(R.string.guide_manage_sources))
        if (selected == null) {
            Text(stringResource(R.string.guide_feed_no_playlist), color = C.Secondary, fontSize = 13.sp)
            SettingRow(stringResource(R.string.playlists), onPlaylists, Modifier.focusRequester(first))
        } else if (editor != null) {
            Field(stringResource(R.string.guide_feed_url), draft, { draft = it }, Modifier.focusRequester(inputFocus), enabled = !busy)
            SettingRow(stringResource(R.string.guide_feed_save), {
                val index = editor ?: return@SettingRow
                val next = manual.toMutableList()
                if (index == -1) next.add(draft) else if (index in next.indices) next[index] = draft
                save(next)
            }, enabled = !busy)
            SettingRow(stringResource(R.string.guide_clear_no), { editor = null }, enabled = !busy)
        } else {
            if (sources.size > 1 && !busy) {
                SettingChoice(stringResource(R.string.guide_select_source), sources, selected, { it.name },
                    Modifier.focusRequester(first)) { selectedId = it.id }
            } else Text(selected.name, color = C.Text, fontSize = 15.sp)
            if (failed) SettingRow(stringResource(R.string.ui_load_failed), { revision++ })
            else if (data == null) Text(stringResource(R.string.settings_loading), color = C.Secondary)
            else {
                val addModifier = if (sources.size == 1) Modifier.focusRequester(first) else Modifier
                SettingRow(stringResource(R.string.guide_feed_add), { draft = ""; editor = -1 },
                    addModifier, enabled = !busy && manual.size < GuideFeeds.MAX_URLS)
                Text(stringResource(R.string.guide_feed_priority), color = C.Secondary, fontSize = 12.sp)
                manual.forEachIndexed { index, url ->
                    val host = url.toHttpUrlOrNull()?.host.orEmpty()
                    // Do not display token-bearing URL paths/query strings in the list.
                    SettingRow(stringResource(R.string.guide_feed_item, index + 1, host),
                        { draft = url; editor = index }, enabled = !busy,
                        hint = stringResource(R.string.guide_feed_edit))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SettingRow(stringResource(R.string.guide_feed_up), {
                            val next = manual.toMutableList(); java.util.Collections.swap(next, index, index - 1); save(next)
                        }, Modifier.weight(1f), enabled = !busy && index > 0, symbol = "")
                        SettingRow(stringResource(R.string.guide_feed_down), {
                            val next = manual.toMutableList(); java.util.Collections.swap(next, index, index + 1); save(next)
                        }, Modifier.weight(1f), enabled = !busy && index < manual.lastIndex, symbol = "")
                        SettingRow(stringResource(R.string.guide_feed_remove), {
                            save(manual.filterIndexed { i, _ -> i != index })
                        }, Modifier.weight(1f), enabled = !busy, symbol = "")
                    }
                }
                SettingRow(stringResource(R.string.guide_feed_auto), { save(emptyList()) },
                    selected = data.manual?.isEmpty() == true || (data.manual == null && data.legacy.isBlank()), enabled = !busy)
                if (data.manual != null) SettingRow(stringResource(R.string.guide_feed_legacy), { save(null) }, enabled = !busy)
                Text(stringResource(R.string.guide_feed_header_count, data.header.size), color = C.Secondary, fontSize = 12.sp)
                if (published.none { it.sourceId == id }) Text(stringResource(R.string.guide_feed_import_hint), color = C.Secondary, fontSize = 12.sp)
            }
        }
        if (busy) Text(stringResource(R.string.ui_loading), color = C.Secondary)
        message?.let { Text(stringResource(it), color = C.Secondary, fontSize = 13.sp) }
        SettingRow(stringResource(R.string.guide_feed_back), onBack, enabled = !busy)
    }
}
