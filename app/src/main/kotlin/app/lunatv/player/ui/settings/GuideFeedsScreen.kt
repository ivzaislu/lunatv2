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
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.GuideCacheStatus
import app.lunatv.player.ui.sources.Field
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun GuideFeedsScreen(onBack: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val saved by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    var updated by remember(saved, publication) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(saved, publication) {
        updated = try { graph.epg.feedUpdates() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }
    var busy by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<Int?>(null) }
    val first = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }
    SettingsLocalBack(true) { if (!busy) { if (editor != null) editor = null else onBack() } }
    val manual = saved
    if (manual == null) { Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue); return }
    LaunchedEffect(editor, busy) {
        if (!busy) {
            withFrameNanos {}
            runCatching { (if (editor != null) inputFocus else first).requestFocus() }
        }
    }
    fun save(urls: List<String>) {
        if (busy) return
        val valid = try { GuideFeeds.validate(urls) }
        catch (_: IllegalArgumentException) { message = R.string.guide_feed_invalid; return }
        busy = true
        message = null
        scope.launch {
            try {
                graph.settings.setGuideFeeds(valid)
                editor = null
                message = R.string.guide_feed_saved
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.source_storage_error }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsHeading(stringResource(R.string.guide_manage_sources))
        if (editor != null) {
            Field(stringResource(R.string.guide_feed_url), draft, { draft = it }, Modifier.focusRequester(inputFocus), enabled = !busy)
            SettingRow(stringResource(R.string.guide_feed_save), {
                val index = editor ?: return@SettingRow
                val next = manual.toMutableList()
                if (index == -1) next.add(draft) else if (index in next.indices) next[index] = draft
                save(next)
            }, enabled = !busy)
            SettingRow(stringResource(R.string.guide_clear_no), { editor = null }, enabled = !busy)
        } else {
            run {
                val addModifier = Modifier.focusRequester(first)
                SettingRow(stringResource(R.string.guide_feed_add), { draft = ""; editor = -1 },
                    addModifier, enabled = !busy && manual.size < GuideFeeds.MAX_URLS)
                Text(stringResource(R.string.guide_feed_priority), color = C.Secondary, style = T.MenuValue)
                manual.forEachIndexed { index, url ->
                    val host = url.toHttpUrlOrNull()?.host.orEmpty()
                    // Do not display token-bearing URL paths/query strings in the list.
                    SettingRow(stringResource(R.string.guide_feed_item, index + 1, host),
                        { draft = url; editor = index }, enabled = !busy,
                        hint = stringResource(R.string.guide_feed_edit))
                    updated[url]?.let { loaded ->
                        Text(stringResource(R.string.guide_last_update, java.text.DateFormat.getDateTimeInstance(
                            java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(loaded))),
                            color = C.Secondary, style = T.MenuValue)
                    }
                    SettingRow(stringResource(R.string.guide_feed_refresh), {
                        busy = true
                        message = null
                        scope.launch {
                            try {
                                message = when (graph.epg.refreshFeed(url)) {
                                    GuideCacheStatus.READY -> R.string.guide_update_done
                                    GuideCacheStatus.STALE -> R.string.guide_stale
                                    GuideCacheStatus.NO_SOURCE -> R.string.guide_no_source
                                    GuideCacheStatus.UPDATING -> R.string.ui_loading
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { message = R.string.ui_load_failed }
                            finally { busy = false }
                        }
                    }, enabled = !busy)
                    Row(horizontalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        CompactAction("↑", stringResource(R.string.guide_feed_up), {
                            val next = manual.toMutableList(); java.util.Collections.swap(next, index, index - 1); save(next)
                        }, enabled = !busy && index > 0)
                        CompactAction("↓", stringResource(R.string.guide_feed_down), {
                            val next = manual.toMutableList(); java.util.Collections.swap(next, index, index + 1); save(next)
                        }, enabled = !busy && index < manual.lastIndex)
                        SettingRow(stringResource(R.string.guide_feed_remove), {
                            save(manual.filterIndexed { i, _ -> i != index })
                        }, Modifier.weight(1f), enabled = !busy, symbol = "")
                    }
                }
                if (manual.isEmpty()) Text(stringResource(R.string.guide_feed_auto), color = C.Secondary, style = T.MenuValue)
            }
        }
        if (busy) Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
        message?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
    }
}
