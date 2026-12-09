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
import app.lunatv.core.GuideFeeds
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.epgFeedScope
import app.lunatv.player.data.guideFeedDisplayName
import app.lunatv.player.ui.components.TvEditableField
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun GuideFeedsScreen(first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val saved by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = null)
    val names by graph.settings.guideFeedNames.collectAsStateWithLifecycle(initialValue = null)
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    val visible = LocalSettingsPageVisible.current
    val scope = rememberCoroutineScope()
    var updated by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val addFocus = remember { FocusRequester() }
    var restoreAdd by remember { mutableStateOf(false) }
    LaunchedEffect(saved, publication, visible, busy) {
        if (visible) updated = try { graph.epg.feedUpdates() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }
    val urls = saved
    val titles = names
    if (urls == null || titles == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(visible, restoreAdd) {
        if (visible && restoreAdd) {
            repeat(6) {
                withFrameNanos {}
                if (runCatching { addFocus.requestFocus() }.isSuccess) {
                    restoreAdd = false
                    return@LaunchedEffect
                }
            }
            restoreAdd = false
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        urls.forEachIndexed { index, url ->
            key(url) {
                val title = guideFeedDisplayName(url, titles)
                SettingsPageLink(title, if (index == 0) Modifier.focusRequester(first) else Modifier,
                    value = updated[url]?.let { stringResource(R.string.guide_last_update, guideDate(it)) },
                    enabled = !busy) { input ->
                    GuideFeedDetailsScreen(url, titles[epgFeedScope(url)].orEmpty(), input) { restoreAdd = true }
                }
            }
        }
        SettingsPageLink(stringResource(R.string.guide_feed_add),
            (if (urls.isEmpty()) Modifier.focusRequester(first) else Modifier).focusRequester(addFocus),
            enabled = !busy && urls.size < GuideFeeds.MAX_URLS) { input ->
            GuideFeedAddScreen(input) { url, name -> graph.settings.saveGuideFeed(null, url, name) }
        }
        if (urls.isNotEmpty()) {
            SettingRow(stringResource(R.string.guide_refresh_saved), {
                if (!busy) {
                    busy = true
                    message = null
                    scope.launch {
                        try { message = graph.epg.refreshSavedFeeds().messageRes() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { message = R.string.ui_load_failed }
                        finally { busy = false }
                    }
                }
            }, enabled = !busy)
            GuideImportStatus()
        }
        message?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
    }
}

@Composable
private fun GuideFeedFields(name: String, onName: (String) -> Unit, url: String,
                            onUrl: (String) -> Unit, first: FocusRequester, enabled: Boolean) {
    TvEditableField(stringResource(R.string.source_name), name, { onName(it.take(120)) },
        Modifier.focusRequester(first), enabled = enabled, placeholder = stringResource(R.string.playlist_auto))
    // URLs may contain provider credentials. Do not expose them in the list.
    TvEditableField(stringResource(R.string.guide_feed_url), url, onUrl,
        enabled = enabled, secret = true)
}

/** The same editor adds an EPG feed from the library or from a playlist. */
@Composable
internal fun GuideFeedAddScreen(first: FocusRequester, save: suspend (String, String) -> Unit) {
    val navigator = LocalSettingsPages.current
    val page = remember { navigator.stack.last() }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        GuideFeedFields(name, { name = it }, url, { url = it }, first, !busy)
        SettingRow(stringResource(R.string.guide_feed_add), {
            if (!busy) {
                busy = true
                error = null
                scope.launch {
                    try { save(url, name); navigator.popIfCurrent(page) }
                    catch (e: CancellationException) { throw e }
                    catch (_: IllegalArgumentException) { error = R.string.guide_feed_invalid }
                    catch (_: Exception) { error = R.string.source_storage_error }
                    finally { busy = false }
                }
            }
        }, enabled = !busy && url.isNotBlank())
        error?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun GuideFeedDetailsScreen(original: String, originalName: String, first: FocusRequester,
                                   onRemovedOrReplaced: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val navigator = LocalSettingsPages.current
    val page = remember { navigator.stack.last() }
    val urls by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(originalName) }
    var url by remember { mutableStateOf(original) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val dirty = name.trim() != originalName || url.trim() != original
    fun runAction(action: suspend () -> Int?) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { message = action() }
            catch (e: CancellationException) { throw e }
            catch (_: IllegalArgumentException) { message = R.string.guide_feed_invalid }
            catch (_: Exception) { message = R.string.ui_load_failed }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        GuideFeedFields(name, { name = it }, url, { url = it }, first, !busy)
        if (dirty) SettingRow(stringResource(R.string.guide_feed_save), {
            runAction {
                graph.settings.saveGuideFeed(original, url, name)
                if (url.trim() != original) onRemovedOrReplaced()
                navigator.popIfCurrent(page)
                null
            }
        }, enabled = !busy && url.isNotBlank())
        val index = urls.indexOf(original)
        if (!dirty && !busy && urls.size > 1 && index >= 0) {
            SettingChoice(stringResource(R.string.guide_feed_order), urls.indices.toList(), index,
                { (it + 1).toString() }) { target ->
                if (target != index) runAction { graph.settings.moveGuideFeed(original, target); null }
            }
        }
        SettingRow(stringResource(R.string.guide_feed_refresh), {
            runAction { graph.epg.refreshFeed(original).messageRes() }
        }, enabled = !dirty && !busy)
        SettingsConfirmLink(stringResource(R.string.guide_feed_remove), stringResource(R.string.guide_feed_remove),
            { runAction {
                graph.settings.removeGuideFeed(original)
                onRemovedOrReplaced()
                navigator.popIfCurrent(page)
                null
            } }, enabled = !dirty && !busy, message = stringResource(R.string.guide_feed_delete_confirm))
        if (busy) Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
        message?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}
