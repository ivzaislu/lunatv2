package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.PlaylistListing
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.*
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.components.CatalogSearch
import app.lunatv.player.ui.guide.GuideMappingContent
import app.lunatv.player.ui.components.TvEditableField
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

private fun EpgIssueFilter.label() = when (this) {
    EpgIssueFilter.ALL -> R.string.epg_binding_all
    EpgIssueFilter.MISSING -> R.string.epg_binding_missing
    EpgIssueFilter.AMBIGUOUS -> R.string.epg_binding_ambiguous
    EpgIssueFilter.INVALID_MANUAL -> R.string.epg_binding_invalid
    EpgIssueFilter.NO_PROGRAMME -> R.string.epg_binding_no_programme
    EpgIssueFilter.MANUAL -> R.string.epg_binding_manual
}

private fun EpgBindingIssue.label() = when (match.kind) {
    EpgMatchKind.MISSING -> R.string.epg_binding_missing
    EpgMatchKind.AMBIGUOUS -> R.string.epg_binding_ambiguous
    EpgMatchKind.INVALID_MANUAL -> R.string.epg_binding_invalid
    else -> if (hasProgramme) R.string.epg_binding_manual else R.string.epg_binding_no_programme
}

@Composable
internal fun GuideBindingsScreen(first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val catalogs by graph.epg.sources.collectAsStateWithLifecycle(initialValue = emptyList())
    val feeds by graph.settings.activeGuideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val selections by graph.settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = emptyMap())
    // Manual XMLTV binding is only supported for playlists using shared feeds.
    // Provider-only playlists must not report a misleading missing global cache.
    val sources = if (feeds.isEmpty()) emptyList() else catalogs.filter {
        selections[it.sourceId]?.isEmpty() != true
    }
    val overrides by graph.settings.guideMappings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    var sourceId by remember { mutableStateOf<String?>(null) }
    val source = sources.firstOrNull { it.sourceId == sourceId } ?: sources.firstOrNull()
    var filter by remember { mutableStateOf(EpgIssueFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var pages by remember(source, filter, query, feeds, publication, selections) { mutableStateOf(listOf(0)) }
    var retry by remember { mutableIntStateOf(0) }
    var returnIndex by remember { mutableStateOf<Int?>(null) }
    val controls = first
    val itemFocus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val list = rememberLazyListState()
    var result by remember(source, filter, query, pages, feeds, publication, overrides, selections, retry) { mutableStateOf<EpgIssuePage?>(null) }
    var loading by remember(source, filter, query, pages, feeds, publication, overrides, selections, retry) { mutableStateOf(true) }
    var failed by remember(source, filter, query, pages, feeds, publication, overrides, selections, retry) { mutableStateOf(false) }
    LaunchedEffect(source, filter, query, pages, feeds, publication, overrides, selections, retry) {
        try {
            result = source?.let { graph.epg.bindingIssues(it, filter, query, pages.last()) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    LaunchedEffect(source) { withFrameNanos {}; runCatching { controls.requestFocus() } }
    LaunchedEffect(result, loading, returnIndex) {
        val restore = returnIndex ?: return@LaunchedEffect
        if (loading) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        val count = result?.rows?.size ?: 0
        if (count > 0) {
            list.scrollToItem(restore.coerceIn(0, count - 1))
            for (attempt in 0 until 6) { withFrameNanos {}; if (runCatching { itemFocus.requestFocus() }.isSuccess) break }
        } else { withFrameNanos {}; runCatching { controls.requestFocus() } }
        returnIndex = null
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        if (source == null) {
            Text(stringResource(R.string.guide_no_catalog), color = C.Secondary, style = T.MenuValue)
        } else {
            SettingChoice(stringResource(R.string.guide_select_source), sources, source,
                { it.name }, Modifier.focusRequester(controls)) { sourceId = it.sourceId }
            SettingsPageLink(stringResource(R.string.epg_check_matching)) { input ->
                GuideMatchingScreen(input, detailed = false)
            }
            SettingChoice(stringResource(R.string.epg_binding_filter), EpgIssueFilter.entries, filter,
                { stringResource(it.label()) }) { filter = it }
            TvEditableField(stringResource(R.string.ui_search), query, { query = it.take(512) })
            if (query.isNotBlank()) SettingRow(stringResource(R.string.ui_clear), { query = "" })
            SettingRow(stringResource(R.string.catalog_reload), { retry++ }, enabled = !loading)
            val page = result
            when {
                loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
                failed -> Text(stringResource(R.string.ui_load_failed), color = C.Secondary, style = T.MenuValue)
                page == null -> Text(stringResource(R.string.epg_no_published_cache), color = C.Secondary, style = T.MenuValue)
                else -> {
                    Text(stringResource(R.string.epg_binding_page, pages.size, page.rows.size, page.checked),
                        color = C.Secondary, style = T.MenuValue)
                    if (page.rows.isEmpty()) Text(stringResource(R.string.epg_binding_empty), color = C.Secondary, style = T.MenuValue)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        itemsIndexed(page.rows, key = { _, issue -> issue.row.ref.stableId }) { index, issue ->
                            val restore = returnIndex?.coerceIn(0, page.rows.lastIndex)
                            SettingsPageLink(issue.row.title.ifBlank { stringResource(R.string.catalog_channel, issue.row.ref.ordinal + 1) },
                                if (index == restore) Modifier.focusRequester(itemFocus) else Modifier,
                                value = stringResource(issue.label()), hint = issue.match.id?.take(160),
                                channelTitle = true) { _ ->
                                val navigator = LocalSettingsPages.current
                                val currentPage = remember { navigator.stack.last() }
                                GuideMappingContent(issue.row) {
                                    returnIndex = index
                                    navigator.popIfCurrent(currentPage)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TvButton(stringResource(R.string.epg_binding_previous), { pages = pages.dropLast(1) },
                            Modifier.weight(1f), enabled = pages.size > 1)
                        TvButton(stringResource(R.string.epg_binding_next), { page.nextPage?.let { pages = pages + it } },
                            Modifier.weight(1f), enabled = page.nextPage != null)
                    }
                }
            }
        }
    }
}
