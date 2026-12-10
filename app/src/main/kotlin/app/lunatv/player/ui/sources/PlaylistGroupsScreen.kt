package app.lunatv.player.ui.sources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.MovieSource
import app.lunatv.player.ui.settings.*
import app.lunatv.player.ui.components.TvActionSurface
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect

private data class GroupRow(val id: String, val name: String, val channels: Int? = null)

@Composable
internal fun PlaylistGroupsScreen(source: Source, back: () -> Unit) {
    SettingsLocalBack(true, back)
    val kinds = buildList {
        if (source.loadLive && source.kind != SourceKind.VPORTAL) add(MediaKind.LIVE)
        if (source.kind == SourceKind.VPORTAL) {
            if (source.loadMovies || source.loadSeries) add(MediaKind.MOVIE)
        } else if (source.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER)) {
            if (source.loadMovies) add(MediaKind.MOVIE)
            if (source.loadSeries) add(MediaKind.SERIES)
        }
    }
    val first = remember(source.id) { FocusRequester() }
    if (kinds.size == 1) {
        ContentGroupsScreen(source, kinds.single(), first)
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            kinds.forEachIndexed { index, kind ->
                SettingsPageLink(stringResource(when (kind) {
                    MediaKind.LIVE -> R.string.nav_tv
                    MediaKind.MOVIE -> R.string.nav_movies
                    else -> R.string.nav_series
                }), Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier)) { input ->
                    ContentGroupsScreen(source, kind, input)
                }
            }
        }
        LaunchedEffect(source.id) { withFrameNanos {}; runCatching { first.requestFocus() } }
    }
}

@Composable
private fun ContentGroupsScreen(source: Source, kind: MediaKind, first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val live = kind == MediaKind.LIVE
    val editor = rememberGroupEditor(source.id, kind)
    val policy = editor.policy ?: PlaylistGroupPolicy()
    val policyReady = editor.policy != null
    val visible = LocalSettingsPageVisible.current
    fun update(action: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) = editor.update(action)

    var request by remember(source.id, kind) { mutableIntStateOf(0) }
    var loading by remember(source.id, kind) { mutableStateOf(true) }
    var loadFailed by remember(source.id, kind) { mutableStateOf(false) }
    var categories by remember(source.id, kind) { mutableStateOf<List<VodCategory>?>(null) }
    val liveRows: List<GroupRow>
    if (live) {
        val flow = remember(source.id) { graph.sources.liveGroups(source.id) }
        val loaded by flow.collectAsStateWithLifecycle(initialValue = null)
        liveRows = remember(loaded) { loaded.orEmpty().map { GroupRow(it.id, it.name, it.count) } }
        LaunchedEffect(loaded) { loading = loaded == null }
    } else {
        liveRows = emptyList()
        val revisions by graph.sources.summarySources.collectAsStateWithLifecycle(initialValue = null)
        val revision: MovieSource? = revisions?.firstOrNull { it.id == source.id }
        var completedRequest by remember(source.id, kind, revision) { mutableIntStateOf(-1) }
        LaunchedEffect(revision, source.enabled, visible, request) {
            if (!visible || revision == null || completedRequest == request) return@LaunchedEffect
            loadFailed = false
            loading = true
            try {
                if (!source.enabled) {
                    val pair = graph.vodCategories.peek(listOf(revision))[source.id]
                    categories = (if (kind == MediaKind.MOVIE) pair?.first else pair?.second)?.categories
                } else {
                    graph.vodCategories.observe(listOf(revision), kind, force = request > 0).collect { result ->
                        result.summaries[source.id]?.let { categories = it.categories }
                        loading = result.loading
                        loadFailed = result.failed
                    }
                }
                completedRequest = request
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { loadFailed = true; completedRequest = request }
            finally { loading = false }
        }
    }
    val groups = if (live) liveRows else remember(categories, source.id, kind) {
        categories.orEmpty().map { GroupRow(vodGroupId(source.id, kind, it.id), it.title) }
    }
    val ready = policyReady && (live && !loading || !live && categories != null)
    val rows = remember(groups, policy.alphabetical) {
        if (policy.alphabetical) groups.sortedBy { it.name.lowercase(Locale.ROOT) } else groups
    }
    val blocks = remember(rows) { rows.groupBy { GroupPrefix.code(it.name) } }
    val prefixes = blocks.keys.filterNotNull()
    val ids = remember(groups) { groups.map { it.id } }
    val list = remember(source.id, kind) { androidx.compose.foundation.lazy.LazyListState() }
    LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                if (!live) SettingRow(stringResource(R.string.diag_refresh), { if (!loading) request++ },
                    Modifier.then(if (source.enabled) Modifier.focusRequester(first) else Modifier), enabled = source.enabled)
                if (loading || !policyReady) Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
                if (loadFailed || editor.failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, style = T.MenuValue)
                if (!live && !source.enabled && categories == null && !loading)
                    Text(stringResource(R.string.groups_enable_source), color = C.Secondary, style = T.MenuValue)
                if (ready) {
                    SettingChoice(stringResource(R.string.playlist_group_sort), listOf(false, true), policy.alphabetical,
                        title = { stringResource(if (it) R.string.playlist_sort_name else R.string.playlist_group_original) },
                        modifier = Modifier.then(if (live || !source.enabled) Modifier.focusRequester(first) else Modifier)) { value ->
                        update { it.copy(alphabetical = value) }
                    }
                    SettingRow(stringResource(R.string.playlist_show_all_groups), { update { it.setAll(ids, true) } })
                    SettingRow(stringResource(R.string.playlist_hide_all_groups), { update { it.setAll(ids, false) } })
                    SettingRow(stringResource(R.string.playlist_show_new_groups), {
                        update { it.setShowNew(ids, !it.showNew) }
                    }, checked = policy.showNew)
                    if (live) SettingsPageLink(stringResource(R.string.playlist_manage_channels)) { input ->
                        PlaylistChannelsScreen(source.id, input)
                    }
                    SettingsHeading(stringResource(R.string.ui_groups))
                }
            }
        }
        if (ready && prefixes.isNotEmpty()) {
            items(prefixes, key = { "prefix:$it" }) { prefix ->
                val children = blocks[prefix].orEmpty()
                val active = policy.prefixEnabled(prefix)
                val count = children.count { policy.visible(it.id, it.name) }
                PrefixBlockRow(prefix, children, source.id, kind, active, count, ::update)
            }
            val other = blocks[null].orEmpty()
            if (other.isNotEmpty()) item(key = "other") {
                SettingsPageLink(stringResource(R.string.groups_other),
                    value = stringResource(R.string.groups_visible_count, other.count { policy.visible(it.id, it.name) }, other.size)) { input ->
                    GroupBlockScreen(null, other, source.id, kind, input)
                }
            }
        } else if (ready) {
            items(rows, key = { it.id }) { row -> GroupToggle(row, policy, ::update) }
        }
    }
    var requested by remember { mutableStateOf(false) }
    LaunchedEffect(ready, live, source.enabled, visible) {
        if (!visible || requested) return@LaunchedEffect
        if (live && !ready) return@LaunchedEffect
        if (!live && !source.enabled && !ready) return@LaunchedEffect
        withFrameNanos {}
        requested = runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false)
    }
}

/** The page that displays a toggle observes DataStore itself. Writes belong
 * to the application, not to a lazy row that can disappear during Back/scroll. */
private data class GroupEditor(val policy: PlaylistGroupPolicy?, val failed: Boolean,
                               val update: ((PlaylistGroupPolicy) -> PlaylistGroupPolicy) -> Unit)

@Composable
private fun rememberGroupEditor(sourceId: String, kind: MediaKind): GroupEditor {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val live = kind == MediaKind.LIVE
    val policy = if (live) {
        val values by graph.settings.playlistGroups.collectAsStateWithLifecycle(initialValue = null)
        values?.let { it[sourceId] ?: PlaylistGroupPolicy() }
    } else {
        val values by graph.settings.vodGroupPolicies.collectAsStateWithLifecycle(initialValue = null)
        values?.let { it[kind to sourceId] ?: PlaylistGroupPolicy() }
    }
    var failed by remember(sourceId, kind) { mutableStateOf(false) }
    return GroupEditor(policy, failed) { action ->
        if (policy != null) graph.historyScope.launch {
            try {
                if (live) graph.settings.updatePlaylistGroups(sourceId, action)
                else graph.settings.updateVodGroups(sourceId, kind, action)
                withContext(Dispatchers.Main.immediate) { failed = false }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { withContext(Dispatchers.Main.immediate) { failed = true } }
        }
    }
}

@Composable
private fun PrefixBlockRow(prefix: String, children: List<GroupRow>, sourceId: String, kind: MediaKind,
                           active: Boolean, count: Int, update: ((PlaylistGroupPolicy) -> PlaylistGroupPolicy) -> Unit) {
    val navigator = LocalSettingsPages.current
    val visible = LocalSettingsPageVisible.current
    val row = remember { FocusRequester() }
    val detail = remember { FocusRequester() }
    var restore by remember { mutableStateOf(false) }
    // A normal OK on the large row immediately toggles the entire block.
    // The separate arrow opens individual groups using the same page host.
    val label = stringResource(R.string.groups_open_block, prefix)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(prefix, { update { it.setPrefix(prefix, !it.prefixEnabled(prefix)) } },
            Modifier.weight(1f).focusRequester(row),
            value = stringResource(R.string.groups_visible_count, count, children.size), checked = active)
        TvActionSurface(onClick = {
            val first = FocusRequester()
            navigator.push(SettingsPages.Page(prefix, restore = { restore = true }) {
                GroupBlockScreen(prefix, children, sourceId, kind, first)
            })
        }, modifier = Modifier.width(40.dp).focusRequester(detail).semantics { contentDescription = label },
            enabled = visible) {
            Text("›", style = T.MenuLabel)
        }
    }
    LaunchedEffect(restore, visible) {
        if (restore && visible) {
            repeat(6) {
                withFrameNanos {}
                if (runCatching { val result: Any? = detail.requestFocus(); result != false }.getOrDefault(false)) {
                    restore = false
                    return@LaunchedEffect
                }
            }
            restore = false
        }
    }
}

@Composable
private fun GroupToggle(row: GroupRow, policy: PlaylistGroupPolicy,
                        update: ((PlaylistGroupPolicy) -> PlaylistGroupPolicy) -> Unit, modifier: Modifier = Modifier,
                        enabled: Boolean = true) {
    SettingRow(row.name.ifBlank { stringResource(R.string.catalog_ungrouped) },
        { update { it.setVisible(row.id, !it.visible(row.id)) } }, modifier,
        value = row.channels?.let { stringResource(R.string.playlist_channels, it.toString()) },
        checked = policy.visible(row.id, row.name), enabled = enabled)
}

@Composable
private fun GroupBlockScreen(prefix: String?, rows: List<GroupRow>, sourceId: String, kind: MediaKind,
                             first: FocusRequester) {
    val editor = rememberGroupEditor(sourceId, kind)
    val policy = editor.policy
    if (policy == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    val enabledBlock = prefix == null || policy.prefixEnabled(prefix)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        if (prefix != null) item(key = "master") {
            val enabled = policy.prefixEnabled(prefix)
            SettingRow(stringResource(R.string.groups_enable_block), { editor.update { it.setPrefix(prefix, !it.prefixEnabled(prefix)) } },
                Modifier.focusRequester(first), checked = enabled)
            if (!enabled) Text(stringResource(R.string.groups_block_disabled_hint), color = C.Secondary, style = T.MenuValue)
        }
        if (editor.failed) item(key = "error") {
            Text(stringResource(R.string.source_storage_error), color = C.Secondary, style = T.MenuValue)
        }
        items(rows, key = { it.id }) { row ->
            GroupToggle(row, policy, editor.update, Modifier.then(if (prefix == null && row == rows.firstOrNull())
                Modifier.focusRequester(first) else Modifier), enabled = enabledBlock)
        }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}


/** Read the original immutable index, including hidden rows, so toggling is reversible.
 * No channel URL or provider call is needed. Retain only one 50-row page. */
@Composable
internal fun PlaylistChannelsScreen(sourceId: String, first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val catalogs by graph.catalogReader.sources.collectAsStateWithLifecycle(initialValue = null)
    val source = catalogs?.firstOrNull { it.sourceId == sourceId }
    val editor = rememberGroupEditor(sourceId, MediaKind.LIVE)
    val policy = editor.policy
    var index by remember(source) { mutableStateOf<PlaylistIndex?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source) {
        try { index = source?.let { graph.catalogReader.index(it) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    var group by remember(sourceId) { mutableStateOf<String?>(null) }
    var query by remember(sourceId) { mutableStateOf("") }
    var hiddenOnly by remember(sourceId) { mutableStateOf(false) }
    var page by remember(source, group, query, hiddenOnly) { mutableIntStateOf(0) }
    val base = index
    val selectedGroup = base?.groups?.firstOrNull { it.id == group }
    val groups = remember(base) { listOf<PlaylistGroup?>(null) + base?.groups.orEmpty() }
    // A normal toggle changes only the switch, not the page/focus identity.
    val hiddenFilter = if (hiddenOnly) policy?.hiddenChannels else null
    val result by produceState<Pair<List<PlaylistListing>, Boolean>?>(null, base, policy != null, hiddenFilter, group, query, hiddenOnly, page) {
        if (base == null || policy == null) value = null
        else value = withContext(Dispatchers.Default) {
            val needle = query.trim()
            val rows = base.snapshotRows().asSequence().filter {
                (group == null || it.groupId == group) &&
                    (!hiddenOnly || it.ref.stableId in hiddenFilter.orEmpty()) &&
                    (needle.isEmpty() || it.title.contains(needle, ignoreCase = true))
            }.drop(page * 50).take(51).toList()
            rows.take(50) to (rows.size > 50)
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        if (failed || editor.failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, style = T.MenuValue)
        if (catalogs != null && source == null) Text(stringResource(R.string.guide_no_catalog), color = C.Secondary, style = T.MenuValue)
        else if (base == null || policy == null) Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        else {
            SettingChoice(stringResource(R.string.ui_groups), groups, selectedGroup,
                title = { it?.name?.ifBlank { stringResource(R.string.catalog_ungrouped) } ?: stringResource(R.string.playlist_show_all_groups) },
                modifier = Modifier.focusRequester(first)) { group = it?.id }
            app.lunatv.player.ui.components.TvEditableField(stringResource(R.string.ui_search), query, { query = it.take(120) })
            SettingRow(stringResource(R.string.playlist_hidden_channels), { hiddenOnly = !hiddenOnly }, checked = hiddenOnly)
            val groupNames = remember(base) { base.groups.associate { it.id to it.name } }
            val loaded = result
            if (loaded == null) Text(stringResource(R.string.ui_loading), color = C.Secondary)
            else {
                if (loaded.first.isEmpty()) Text(stringResource(R.string.epg_binding_empty), color = C.Secondary)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    items(loaded.first, key = { it.ref.stableId }) { row ->
                        SettingRow(row.title, { editor.update { it.setChannelVisible(row.ref.stableId, !it.channelVisible(row.ref.stableId)) } },
                            hint = groupNames[row.groupId], checked = policy.channelVisible(row.ref.stableId), channelTitle = true)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.lunatv.player.ui.TvButton(stringResource(R.string.epg_binding_previous), { page-- },
                        Modifier.weight(1f), enabled = page > 0)
                    app.lunatv.player.ui.TvButton(stringResource(R.string.epg_binding_next), { page++ },
                        Modifier.weight(1f), enabled = loaded.second)
                }
            }
        }
    }
    LaunchedEffect(base != null && policy != null) {
        if (base != null && policy != null) { withFrameNanos {}; runCatching { first.requestFocus() } }
    }
}
