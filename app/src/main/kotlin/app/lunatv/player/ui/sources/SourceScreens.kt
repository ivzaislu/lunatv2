package app.lunatv.player.ui.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.data.CatalogSummary
import app.lunatv.player.data.epgFeedScope
import app.lunatv.player.data.PlaylistSort
import app.lunatv.core.PlaylistGroupPolicy
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.VodCategorySummary
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.ui.settings.SettingsLocalBack
import app.lunatv.player.ui.settings.SettingChoice
import app.lunatv.player.ui.settings.SettingsPageLink
import app.lunatv.player.ui.settings.SettingsConfirmLink
import app.lunatv.player.ui.settings.LocalSettingsPages
import app.lunatv.player.ui.settings.SettingsHeading
import app.lunatv.player.data.ImportProgress
import app.lunatv.player.data.ImportStage
import app.lunatv.core.Connection
import app.lunatv.core.ConnectionLinks
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.settings.SourceTmdbPolicyScreen
import androidx.compose.ui.platform.LocalContext
import app.lunatv.player.LunaApplication
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import app.lunatv.player.ui.label
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
private fun ErrorLine(error: SourceError?) {
    if (error != null) Text(stringResource(if (error == SourceError.INVALID) R.string.source_invalid else R.string.source_storage_error),
        color = C.Text, style = T.MenuLabel)
}

internal enum class SourceEditSection { ALL, NAME, CONNECTION, GUIDE, AGENT, CONTENT, AUTH, FORMAT }
internal enum class PlaylistSettingsChild { GROUPS, TMDB, ADVANCED, GUIDE }

@Composable
internal fun SourceList(sources: List<Source>, busy: Boolean, error: SourceError?,
                        selected: String?, onSelect: (String?) -> Unit,
                        child: PlaylistSettingsChild?, onChild: (PlaylistSettingsChild?) -> Unit,
                        returnSection: SourceEditSection,
                        onAdd: () -> Unit, onEdit: (Source, SourceEditSection) -> Unit, onToggle: (Source) -> Unit,
                        onDelete: (Source, () -> Unit) -> Unit,
                        checks: Map<String, SourceCheck>, onCheck: (Source) -> Unit, onCancelCheck: () -> Unit,
                        catalogs: List<CatalogSummary>, onImport: (Source) -> Unit, progress: ImportProgress? = null,
                        updatingAll: Boolean = false, onUpdateAll: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val settings = graph.settings
    val scope = rememberCoroutineScope()
    val sort by settings.playlistSort.collectAsStateWithLifecycle(initialValue = PlaylistSort.NAME)
    val ordered = remember(sources, sort) {
        when (sort) {
            PlaylistSort.NAME -> sources
            PlaylistSort.NAME_DESC -> sources.sortedByDescending { it.name.lowercase(java.util.Locale.ROOT) }
            PlaylistSort.TYPE -> sources.sortedWith(compareBy({ it.kind.name }, { it.name.lowercase(java.util.Locale.ROOT) }))
        }
    }
    val revisions by graph.sources.summarySources.collectAsStateWithLifecycle(initialValue = emptyList())
    val counts by produceState<Map<String, Pair<VodCategorySummary?, VodCategorySummary?>>>(emptyMap(), revisions, selected) {
        value = graph.vodCategories.peek(revisions)
    }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    var lastSelected by remember { mutableStateOf(selected) }
    var returnChild by remember(selected) { mutableStateOf<PlaylistSettingsChild?>(null) }
    LaunchedEffect(selected) { if (selected != null) lastSelected = selected }
    var settingsError by remember { mutableStateOf(false) }
    fun change(action: suspend () -> Unit) {
        scope.launch {
            try { action(); settingsError = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { settingsError = true }
        }
    }
    fun status(source: Source, saved: CatalogSummary?): Int {
        val check = checks[source.id]
        return when (check?.phase) {
            CheckPhase.CHECKING -> if (check.mode == CheckMode.IMPORT) R.string.source_import_running else R.string.source_check_running
            CheckPhase.ERROR -> if (check.mode == CheckMode.IMPORT) R.string.source_import_error else R.string.source_check_error
            CheckPhase.PARTIAL -> R.string.playlist_partial_saved
            CheckPhase.VERIFIED -> if (saved?.partial == true) R.string.playlist_partial_saved
                else if (check.mode == CheckMode.IMPORT) R.string.source_import_done else R.string.source_check_verified
            null -> if (saved?.partial == true) R.string.playlist_partial_saved
                else if (saved != null) R.string.source_import_done else R.string.unverified
        }
    }
    @Composable fun summary(source: Source, saved: CatalogSummary?): String {
        val parts = mutableListOf<String>()
        if (source.loadLive) parts.add(stringResource(R.string.playlist_channels, saved?.entries?.toString() ?: "—"))
        val pair = counts[source.id]
        if (source.loadMovies && source.kind != SourceKind.M3U) {
            // Stalker VOD includes legacy series; never mislabel the raw count as films.
            val raw = pair?.first?.endpointCounts?.get("vod")
            if (source.kind == SourceKind.STALKER) parts.add(stringResource(R.string.vod_summary_vod_rows, raw?.toString() ?: "—"))
            else parts.add(stringResource(R.string.playlist_movies, raw?.toString() ?: "—"))
        }
        if (source.loadSeries && source.kind != SourceKind.M3U) {
            val raw = pair?.second?.endpointCounts?.get("series")
            if (source.kind == SourceKind.STALKER) parts.add(stringResource(R.string.vod_summary_series_rows, raw?.toString() ?: "—"))
            else parts.add(stringResource(R.string.playlist_series, raw?.toString() ?: "—"))
        }
        return parts.joinToString(" · ")
    }
    val source = sources.firstOrNull { it.id == selected }
    if (source == null) {
        LaunchedEffect(selected) { if (selected != null) onSelect(null) }
        LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            items(ordered, key = { it.id }) { row ->
                val saved = catalogs.firstOrNull { it.sourceId == row.id }
                val check = checks[row.id]
                val subtitle = summary(row, saved)
                val state = if (check?.phase == CheckPhase.CHECKING || check?.phase == CheckPhase.ERROR ||
                    check?.phase == CheckPhase.PARTIAL || saved?.partial == true) stringResource(status(row, saved)) else null
                SettingRow(row.name, { lastSelected = row.id; onSelect(row.id) },
                    Modifier.then(if (row.id == (lastSelected ?: ordered.firstOrNull()?.id)) Modifier.focusRequester(first) else Modifier),
                    value = subtitle.ifBlank { stringResource(row.kind.label()) }, hint = state,
                    playlistEnabled = row.enabled, enabled = !busy)
            }
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    SettingChoice(stringResource(R.string.playlist_sort), PlaylistSort.entries, sort, title = {
                        stringResource(when (it) {
                            PlaylistSort.NAME -> R.string.playlist_sort_name
                            PlaylistSort.NAME_DESC -> R.string.playlist_sort_desc
                            PlaylistSort.TYPE -> R.string.playlist_sort_type
                        })
                    }) { value -> change { settings.setPlaylistSort(value) } }
                    SettingRow(stringResource(R.string.add_source), onAdd,
                        Modifier.then(if (ordered.isEmpty()) Modifier.focusRequester(first) else Modifier), symbol = "+", enabled = !busy)
                    SettingRow(stringResource(if (updatingAll) R.string.cancel else R.string.playlist_update_all),
                        if (updatingAll) onCancelCheck else onUpdateAll,
                        enabled = !busy && (updatingAll || (checks.values.none { it.phase == CheckPhase.CHECKING } &&
                            ordered.any { it.enabled && it.loadLive && it.kind != SourceKind.VPORTAL })))
                    ErrorLine(error)
                    if (settingsError) ErrorLine(SourceError.STORAGE)
                }
            }
        }
        LaunchedEffect(selected, ordered.map { it.id }) {
            val index = ordered.indexOfFirst { it.id == lastSelected }.coerceAtLeast(0)
            if (ordered.isNotEmpty()) list.scrollToItem(index)
            repeat(10) { withFrameNanos {}; if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect }
        }
        return
    }

    SettingsLocalBack(child == null || child == PlaylistSettingsChild.ADVANCED) {
        if (child == PlaylistSettingsChild.ADVANCED) { returnChild = child; onChild(null) }
        else onSelect(null)
    }
    if (child == PlaylistSettingsChild.GUIDE) {
        PlaylistGuideScreen(source, onShift = { onEdit(source, SourceEditSection.GUIDE) }) {
            returnChild = child; onChild(null)
        }
        return
    }
    if (child == PlaylistSettingsChild.GROUPS) {
        PlaylistGroupsScreen(source) { returnChild = child; onChild(null) }
        return
    }
    if (child == PlaylistSettingsChild.TMDB) {
        SourceTmdbPolicyScreen(source) { returnChild = child; onChild(PlaylistSettingsChild.ADVANCED) }
        return
    }
    val saved = catalogs.firstOrNull { it.sourceId == source.id }
    val guideSelections by settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = emptyMap())
    val logoOverrides by settings.playlistLogos.collectAsStateWithLifecycle(initialValue = emptyMap())
    val archiveDisabled by settings.archiveDisabled.collectAsStateWithLifecycle(initialValue = emptySet())
    val check = checks[source.id]
    val active = check?.phase == CheckPhase.CHECKING
    val importing = active && check?.mode == CheckMode.IMPORT
    val checking = active && !importing
    val operationBusy = busy || updatingAll || checks.values.any { it.phase == CheckPhase.CHECKING }
    val connection by produceState<Connection?>(null, source, revisions) {
        value = try { graph.sources.open(source.id)?.second }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val safeAddress = connection?.endpoint?.let { raw ->
        runCatching { android.net.Uri.parse(raw).let { uri ->
            // Only scheme/host/port, never a path or query containing credentials.
            if (uri.host == null) "—" else uri.scheme + "://" + uri.host +
                if (uri.port >= 0) ":" + uri.port else ""
        } }.getOrNull()
    }
    if (child == PlaylistSettingsChild.ADVANCED) {
        val firstAdvanced = remember(source.id) { FocusRequester() }
        val advancedTarget = when (returnSection) {
            SourceEditSection.AGENT -> "agent"
            SourceEditSection.FORMAT -> "format"
            SourceEditSection.AUTH -> "auth"
            else -> if (returnChild == PlaylistSettingsChild.TMDB) "tmdb" else if (source.loadLive) "logo" else "agent"
        }
        fun advancedFocus(id: String) = if (advancedTarget == id) Modifier.focusRequester(firstAdvanced) else Modifier
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    if (source.loadLive && source.kind != SourceKind.VPORTAL) {
                    SettingChoice<ChannelLogoSource?>(stringResource(R.string.settings_logo_source),
                        listOf(null) + ChannelLogoSource.entries, logoOverrides[source.id], modifier = advancedFocus("logo"), title = { value ->
                            stringResource(when (value) {
                                null -> R.string.playlist_logo_global
                                ChannelLogoSource.PLAYLIST_FIRST -> R.string.logo_playlist_first
                                ChannelLogoSource.EPG_FIRST -> R.string.logo_epg_first
                                ChannelLogoSource.PLAYLIST_ONLY -> R.string.logo_playlist_only
                                ChannelLogoSource.EPG_ONLY -> R.string.logo_epg_only
                            })
                        }) { value -> change { settings.setPlaylistLogo(source.id, value) } }
                    val archiveEnabled = source.id !in archiveDisabled
                    SettingRow(stringResource(R.string.library_archive),
                        { change { settings.setArchiveEnabled(source.id, !archiveEnabled) } },
                        value = if (archiveEnabled) stringResource(R.string.playlist_archive_provider) else null,
                        checked = archiveEnabled)

                    }
                    if (source.kind != SourceKind.VPORTAL) {
                        SettingRow("User-Agent", { onEdit(source, SourceEditSection.AGENT) }, advancedFocus("agent"),
                            value = agentLabel(connection?.userAgent.orEmpty()), symbol = "›", enabled = !operationBusy)
                    }
                    if (source.kind == SourceKind.XTREAM)
                        SettingRow(stringResource(R.string.playlist_stream_format), { onEdit(source, SourceEditSection.FORMAT) },
                            advancedFocus("format"), value = connection?.liveFormat ?: "AUTO", symbol = "›", enabled = !operationBusy)
                    if (source.kind == SourceKind.STALKER)
                        SettingRow(stringResource(R.string.playlist_device_auth), { onEdit(source, SourceEditSection.AUTH) },
                            advancedFocus("auth"), symbol = "›", enabled = !operationBusy)
                    if (source.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && (source.loadMovies || source.loadSeries))
                        SettingRow(stringResource(R.string.tmdb_source_policy), { onChild(PlaylistSettingsChild.TMDB) },
                            advancedFocus("tmdb"), symbol = "›")
                    ErrorLine(error)
                }
            }
        }
        LaunchedEffect(source.id, returnSection) { withFrameNanos {}; runCatching { firstAdvanced.requestFocus() } }
        return
    }

    val entry = remember(source.id) { FocusRequester() }
    val target = when {
        importing -> "import"
        checking -> "check"
        returnChild == PlaylistSettingsChild.GROUPS -> "groups"
        returnChild == PlaylistSettingsChild.TMDB -> "tmdb"
        returnChild == PlaylistSettingsChild.ADVANCED -> "advanced"
        returnChild == PlaylistSettingsChild.GUIDE -> SourceEditSection.GUIDE.name
        returnSection != SourceEditSection.ALL -> returnSection.name
        operationBusy -> if (source.loadLive && source.kind != SourceKind.VPORTAL) "groups" else "tmdb"
        else -> "enable"
    }
    fun focusFor(id: String) = if (target == id) Modifier.focusRequester(entry) else Modifier
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                Text(stringResource(source.kind.label()), color = C.Secondary, style = T.MenuValue)
                val summaryText = summary(source, saved)
                if (summaryText.isNotBlank()) Text(summaryText, color = C.Secondary, style = T.MenuValue)
                SettingRow(stringResource(R.string.playlist_enable), { onToggle(source) }, focusFor("enable"),
                    checked = source.enabled, enabled = !operationBusy)
                SettingRow(stringResource(R.string.source_name), { onEdit(source, SourceEditSection.NAME) },
                    focusFor(SourceEditSection.NAME.name), value = source.name, symbol = "›", enabled = !operationBusy)
                SettingRow(stringResource(R.string.source_address), { onEdit(source, SourceEditSection.CONNECTION) },
                    focusFor(SourceEditSection.CONNECTION.name), value = safeAddress ?: "—", symbol = "›", enabled = !operationBusy)
                if (source.loadLive && source.kind != SourceKind.VPORTAL) {
                    val guideChoice = guideSelections[source.id]
                    SettingRow(stringResource(R.string.playlist_epg_sources), { onChild(PlaylistSettingsChild.GUIDE) },
                        focusFor(SourceEditSection.GUIDE.name), value = when {
                            guideChoice == null -> stringResource(R.string.playlist_auto)
                            guideChoice.isEmpty() -> stringResource(R.string.playlist_epg_provider)
                            else -> stringResource(R.string.epg_source_count, guideChoice.size)
                        },
                        symbol = "›", enabled = !operationBusy)
                    SettingRow(stringResource(R.string.playlist_manage_groups), { onChild(PlaylistSettingsChild.GROUPS) },
                        focusFor("groups"), symbol = "›", enabled = source.loadLive)
                }
                if (source.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER))
                SettingRow(stringResource(R.string.content_selection), { onEdit(source, SourceEditSection.CONTENT) },
                    focusFor(SourceEditSection.CONTENT.name), value = listOfNotNull(
                        stringResource(R.string.nav_tv).takeIf { source.loadLive },
                        stringResource(R.string.nav_movies).takeIf { source.loadMovies },
                        stringResource(R.string.nav_series).takeIf { source.loadSeries }).joinToString(" · "), symbol = "›", enabled = !operationBusy)
                if (source.kind != SourceKind.VPORTAL)
                    SettingRow(stringResource(R.string.advanced_options), { onChild(PlaylistSettingsChild.ADVANCED) }, focusFor("advanced"), symbol = "›")
                if (source.kind != SourceKind.VPORTAL) {
                    if (source.loadLive) SettingRow(stringResource(if (importing) R.string.cancel else R.string.playlist_update),
                        { if (importing) onCancelCheck() else onImport(source) },
                        focusFor("import"), enabled = importing || (!operationBusy && source.enabled))
                    if (!source.loadLive || checking)
                        SettingRow(stringResource(if (checking) R.string.cancel else R.string.playlist_check),
                            { if (checking) onCancelCheck() else onCheck(source) },
                            focusFor("check"), enabled = checking || (!operationBusy && source.enabled))
                }
                if (active || check?.phase == CheckPhase.ERROR || saved?.partial == true)
                    Text(stringResource(status(source, saved)), color = C.Secondary, style = T.MenuValue)
                progress?.takeIf { it.sourceId == source.id && check?.mode == CheckMode.IMPORT }?.let { p ->
                    Text(stringResource(R.string.xtream_import_count, p.entries), color = C.Text, style = T.MenuLabel)
                    if (p.failedPage != null) Text(stringResource(R.string.playlist_failed_page, p.failedPage,
                        p.failure?.name.orEmpty()), color = C.Secondary, style = T.MenuValue)
                }
                check?.failure?.let { failure ->
                    Text(stringResource(when (failure) {
                        CheckFailure.STORAGE -> R.string.source_storage_error
                        CheckFailure.ACCESS -> R.string.source_check_access_error
                        CheckFailure.NETWORK -> R.string.source_check_network_error
                        CheckFailure.LIMIT -> R.string.source_check_limit_error
                        CheckFailure.PLAYLIST -> when (source.kind) {
                            SourceKind.STALKER -> R.string.stalker_check_response_error
                            SourceKind.XTREAM -> R.string.xtream_check_response_error
                            else -> R.string.source_check_playlist_error
                        }
                    }), color = C.Text, style = T.MenuLabel)
                }
                if (saved?.partial == true) Text(stringResource(R.string.playlist_partial_hint), color = C.Secondary, style = T.MenuValue)
                ErrorLine(error)
                SettingsConfirmLink(stringResource(R.string.delete_source), stringResource(R.string.delete_source), {
                    onDelete(source) {
                        onSelect(null)
                        change { graph.tmdb.removeSourcePolicy(source.id); settings.removePlaylistGroups(source.id) }
                    }
                }, enabled = !operationBusy, message = stringResource(R.string.confirm_delete, source.name))
            }
        }
    }
    LaunchedEffect(source.id, child, returnSection) {
        repeat(10) { withFrameNanos {}; if (runCatching { val result: Any? = entry.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect }
    }
}

@Composable
private fun PlaylistGuideScreen(source: Source, onShift: () -> Unit, back: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val settings = graph.settings
    val feeds by settings.guideFeeds.collectAsStateWithLifecycle(initialValue = null)
    val selections by settings.playlistGuideSelections.collectAsStateWithLifecycle(initialValue = null)
    val selection = selections?.get(source.id)
    val urls = feeds.orEmpty()
    val ready = feeds != null && selections != null
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    fun change(action: suspend () -> Unit) {
        if (saving || !ready) return
        saving = true
        scope.launch {
            try { action(); failed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { saving = false }
        }
    }
    SettingsLocalBack(true) { if (!saving) back() }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                SettingRow(stringResource(R.string.playlist_auto), { change { settings.setPlaylistGuide(source.id, null) } },
                    Modifier.focusRequester(first), playlistEnabled = selection == null, enabled = ready && !saving)
                SettingRow(stringResource(R.string.playlist_epg_provider), { change { settings.setPlaylistGuide(source.id, emptySet()) } },
                    playlistEnabled = selection?.isEmpty() == true, enabled = ready && !saving)
                SettingsHeading(stringResource(R.string.playlist_saved_epg))
            }
        }
        items(urls, key = { epgFeedScope(it) }) { url ->
            val id = epgFeedScope(url)
            // Display host, never token-bearing path/query; index distinguishes same host.
            val host = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
            val active = selection?.contains(id) == true
            SettingRow("${urls.indexOf(url) + 1}. $host", {
                change {
                    val next = selection.orEmpty().filter { candidate -> urls.any { epgFeedScope(it) == candidate } }.toSet()
                    settings.setPlaylistGuide(source.id, if (active) next - id else next + id)
                }
            }, playlistEnabled = active, enabled = ready && !saving)
        }
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                SettingsPageLink(stringResource(R.string.guide_feed_add), enabled = ready && !saving && urls.size < 32) { input ->
                    val navigator = LocalSettingsPages.current
                    val page = remember { navigator.stack.last() }
                    var draft by remember { mutableStateOf("") }
                    var error by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        Field(stringResource(R.string.epg_address), draft, { draft = it },
                            Modifier.focusRequester(input), secret = true, enabled = !saving)
                        SettingRow(stringResource(R.string.guide_feed_save), {
                            change {
                                try {
                                    settings.addPlaylistGuide(source.id, draft)
                                    navigator.popIfCurrent(page)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error = true }
                            }
                        }, enabled = !saving && draft.isNotBlank())
                        if (error) ErrorLine(SourceError.INVALID)
                    }
                    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { input.requestFocus() } }
                }
                SettingRow(stringResource(R.string.epg_shift), onShift, symbol = "›", enabled = ready && !saving)
                if (failed) ErrorLine(SourceError.INVALID)
            }
        }
    }
    LaunchedEffect(ready) { if (ready) { withFrameNanos {}; runCatching { first.requestFocus() } } }
}

@Composable
private fun PlaylistGroupsScreen(source: Source, back: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val policies by graph.settings.playlistGroups.collectAsStateWithLifecycle(initialValue = emptyMap())
    val policy = policies[source.id] ?: PlaylistGroupPolicy()
    val flow = remember(source.id) { graph.sources.liveGroups(source.id) }
    val groups by flow.collectAsStateWithLifecycle(initialValue = emptyList())
    val rows = remember(groups, policy.alphabetical) {
        if (policy.alphabetical) groups.sortedBy { it.name.lowercase(java.util.Locale.ROOT) } else groups
    }
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    fun update(action: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) {
        scope.launch {
            try { graph.settings.updatePlaylistGroups(source.id, action); failed = false }
            catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        }
    }
    val first = remember { FocusRequester() }
    SettingsLocalBack(true, back)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                SettingChoice(stringResource(R.string.playlist_group_sort), listOf(false, true), policy.alphabetical,
                    title = { stringResource(if (it) R.string.playlist_sort_name else R.string.playlist_group_original) },
                    modifier = Modifier.focusRequester(first)) { value -> update { it.copy(alphabetical = value) } }
                SettingRow(stringResource(R.string.playlist_show_all_groups), { update { it.setAll(groups.map { g -> g.id }, true) } })
                SettingRow(stringResource(R.string.playlist_hide_all_groups), { update { it.setAll(groups.map { g -> g.id }, false) } })
                SettingRow(stringResource(R.string.playlist_show_new_groups), {
                    update { it.setShowNew(groups.map { g -> g.id }, !it.showNew) }
                }, checked = policy.showNew)
                SettingsHeading(stringResource(R.string.ui_groups))
                if (failed) ErrorLine(SourceError.STORAGE)
            }
        }
        items(rows, key = { it.id }) { group ->
            val visible = policy.visible(group.id)
            SettingRow(group.name.ifBlank { stringResource(R.string.catalog_ungrouped) },
                { update { it.setVisible(group.id, !it.visible(group.id)) } },
                value = stringResource(R.string.playlist_channels, group.count.toString()),
                checked = visible)
        }
    }
    LaunchedEffect(source.id) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
                  secret: Boolean = false, enabled: Boolean = true, placeholder: String? = null) {
    app.lunatv.player.ui.components.TvEditableField(label, value, onChange, modifier,
        secret = secret, enabled = enabled, placeholder = placeholder)
}

/** Literal profiles are selectable HTTP header values, not claimed captures of
 * another app. Auto retains the current protocol defaults. Existing custom
 * strings are never rewritten when the chooser opens. */
private val agentProfiles = listOf("", "VLC", "TiviMate/4.6.0", "GSE Smart IPTV", "IPTVSmarters",
    "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250 stbapp ver: 4 rev: 1812 Mobile Safari/533.3")

@Composable
private fun agentLabel(value: String): String = when {
    value.isEmpty() -> stringResource(R.string.playlist_auto)
    value == agentProfiles.last() -> "MAG250"
    value in agentProfiles -> value
    else -> stringResource(R.string.playlist_custom)
}

@Composable
private fun AgentOptions(value: String, onChange: (String) -> Unit, first: FocusRequester, enabled: Boolean) {
    agentProfiles.forEachIndexed { index, agent ->
        SettingRow(agentLabel(agent), { onChange(agent) },
            if (index == 0) Modifier.focusRequester(first) else Modifier,
            playlistEnabled = value == agent, enabled = enabled)
    }
    SettingsPageLink(stringResource(R.string.playlist_custom), value = value.takeIf { it !in agentProfiles },
        enabled = enabled) { input ->
        val navigator = LocalSettingsPages.current
        var draft by remember { mutableStateOf(value.takeIf { it !in agentProfiles }.orEmpty()) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            Field("User-Agent", draft, { draft = it }, Modifier.focusRequester(input))
            SettingRow(stringResource(R.string.ui_apply), { onChange(draft); navigator.pop() }, enabled = draft.isNotBlank())
        }
        LaunchedEffect(Unit) { withFrameNanos {}; runCatching { input.requestFocus() } }
    }
}

@Composable
internal fun SourceForm(kind: SourceKind, editing: SourceEdit?, busy: Boolean, error: SourceError?,
                        first: FocusRequester,
                        onSave: (String, Connection, Boolean, Boolean, Boolean) -> Unit,
                        section: SourceEditSection = SourceEditSection.ALL) {
    val old = editing?.connection
    val source = editing?.source
    var name by remember(source?.id, kind) { mutableStateOf(source?.name.orEmpty()) }
    var endpoint by remember(source?.id, kind) { mutableStateOf(old?.endpoint.orEmpty()) }
    var username by remember(source?.id, kind) { mutableStateOf(old?.username.orEmpty()) }
    var password by remember(source?.id, kind) { mutableStateOf(old?.password.orEmpty()) }
    var mac by remember(source?.id, kind) { mutableStateOf(old?.mac.orEmpty()) }
    var portalKey by remember(source?.id, kind) { mutableStateOf(old?.portalKey.orEmpty()) }
    var agent by remember(source?.id, kind) { mutableStateOf(old?.userAgent.orEmpty()) }
    var epg by remember(source?.id, kind) { mutableStateOf(old?.epgUrl.orEmpty()) }
    var serial by remember(source?.id, kind) { mutableStateOf(old?.serial.orEmpty()) }
    var device1 by remember(source?.id, kind) { mutableStateOf(old?.deviceId.orEmpty()) }
    var device2 by remember(source?.id, kind) { mutableStateOf(old?.deviceId2.orEmpty()) }
    var signature by remember(source?.id, kind) { mutableStateOf(old?.signature.orEmpty()) }
    var format by remember(source?.id, kind) { mutableStateOf(old?.liveFormat ?: "AUTO") }
    var shift by remember(source?.id, kind) { mutableStateOf((old?.epgShiftMinutes ?: 0).toString()) }
    var live by remember(source?.id, kind) { mutableStateOf(source?.loadLive ?: (kind != SourceKind.VPORTAL)) }
    var movies by remember(source?.id, kind) { mutableStateOf(kind != SourceKind.M3U && (source?.loadMovies ?: true)) }
    var series by remember(source?.id, kind) { mutableStateOf(kind != SourceKind.M3U && (source?.loadSeries ?: true)) }
    var link by remember(source?.id, kind) { mutableStateOf("") }
    var invalid by remember(source?.id, kind) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
        if (section == SourceEditSection.ALL || section == SourceEditSection.NAME)
            Field(stringResource(R.string.source_name), name, { name = it }, Modifier.focusRequester(first),
                enabled = !busy, placeholder = stringResource(R.string.playlist_auto))
        if ((section == SourceEditSection.ALL || section == SourceEditSection.CONNECTION) &&
            (kind == SourceKind.VPORTAL || kind == SourceKind.XTREAM)) {
            Field(stringResource(R.string.full_link), link, { value ->
                link = value
                try {
                    val parsed = if (kind == SourceKind.VPORTAL) ConnectionLinks.vportal(value) else ConnectionLinks.xtream(value)
                    endpoint = parsed.endpoint; username = parsed.username; password = parsed.password
                    portalKey = parsed.portalKey; link = ""; invalid = false
                } catch (_: IllegalArgumentException) { invalid = true }
            }, secret = true, enabled = !busy)
        }
        if (section == SourceEditSection.ALL || section == SourceEditSection.CONNECTION) {
        Field(stringResource(R.string.source_address), endpoint, { endpoint = it },
            Modifier.then(if (section == SourceEditSection.CONNECTION) Modifier.focusRequester(first) else Modifier),
            secret = true, enabled = !busy)
        if (kind == SourceKind.XTREAM) {
            Field(stringResource(R.string.source_username), username, { username = it }, enabled = !busy)
            Field(stringResource(R.string.source_password), password, { password = it }, secret = true, enabled = !busy)
        }
        if (kind == SourceKind.STALKER) Field("MAC", mac, { mac = it.uppercase() }, enabled = !busy)
        if (kind == SourceKind.VPORTAL) Field(stringResource(R.string.portal_key), portalKey, { portalKey = it }, secret = true, enabled = !busy)
        if (kind == SourceKind.STALKER && section == SourceEditSection.ALL)
            SettingsPageLink(stringResource(R.string.playlist_device_auth), enabled = !busy) { input ->
                val navigator = LocalSettingsPages.current
                // Keep a draft of this subpage; Back without Apply leaves the add form unchanged.
                var s by remember { mutableStateOf(serial) }
                var d1 by remember { mutableStateOf(device1) }
                var d2 by remember { mutableStateOf(device2) }
                var sig by remember { mutableStateOf(signature) }
                var user by remember { mutableStateOf(username) }
                var pass by remember { mutableStateOf(password) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    Field("Serial Number", s, { s = it }, Modifier.focusRequester(input))
                    Field("Device ID 1", d1, { d1 = it })
                    Field("Device ID 2", d2, { d2 = it })
                    Field("Signature", sig, { sig = it }, secret = true)
                    Field(stringResource(R.string.source_username), user, { user = it })
                    Field(stringResource(R.string.source_password), pass, { pass = it }, secret = true)
                    SettingRow(stringResource(R.string.ui_apply), {
                        serial = s; device1 = d1; device2 = d2; signature = sig; username = user; password = pass
                        navigator.pop()
                    })
                }
                LaunchedEffect(Unit) { withFrameNanos {}; runCatching { input.requestFocus() } }
            }
        }
        if (kind == SourceKind.STALKER && section == SourceEditSection.AUTH) {
            Field("Serial Number", serial, { serial = it },
                if (section == SourceEditSection.AUTH) Modifier.focusRequester(first) else Modifier, enabled = !busy)
            Field("Device ID 1", device1, { device1 = it }, enabled = !busy)
            Field("Device ID 2", device2, { device2 = it }, enabled = !busy)
            Field("Signature", signature, { signature = it }, secret = true, enabled = !busy)
            Field(stringResource(R.string.source_username), username, { username = it }, enabled = !busy)
            Field(stringResource(R.string.source_password), password, { password = it }, secret = true, enabled = !busy)
        }
        if (section == SourceEditSection.FORMAT)
            listOf("AUTO", "TS", "HLS").forEachIndexed { index, option ->
                SettingRow(option, { format = option }, if (index == 0) Modifier.focusRequester(first) else Modifier,
                    playlistEnabled = format == option, enabled = !busy)
            }
        if (section == SourceEditSection.GUIDE) {
            val shifts = ((-1440..1440 step 30).toList() + listOfNotNull(shift.toIntOrNull())).distinct().sorted()
            SettingChoice(stringResource(R.string.epg_shift), shifts, shift.toIntOrNull() ?: 0,
                modifier = Modifier.focusRequester(first), title = { minutes -> String.format(java.util.Locale.ROOT, "%s%d:%02d",
                    if (minutes < 0) "−" else "+", kotlin.math.abs(minutes) / 60, kotlin.math.abs(minutes) % 60) }) {
                shift = it.toString()
            }
        }
        if (section == SourceEditSection.AGENT)
            AgentOptions(agent, { agent = it }, first, !busy)
        if (section == SourceEditSection.CONTENT && kind != SourceKind.M3U) {
        Text(stringResource(R.string.content_selection), color = C.Secondary)
        Column(verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            if (kind != SourceKind.VPORTAL) SettingRow(stringResource(R.string.nav_tv), { live = !live },
                Modifier.then(if (section == SourceEditSection.CONTENT) Modifier.focusRequester(first) else Modifier),
                checked = live, enabled = !busy)
            SettingRow(stringResource(R.string.nav_movies), { movies = !movies },
                Modifier.then(if (section == SourceEditSection.CONTENT && kind == SourceKind.VPORTAL) Modifier.focusRequester(first) else Modifier),
                checked = movies, enabled = !busy)
            SettingRow(stringResource(R.string.nav_series), { series = !series }, checked = series, enabled = !busy)
        }
        }
        if (invalid) ErrorLine(SourceError.INVALID)
        ErrorLine(error)
        Column {
            SettingRow(stringResource(if (busy) R.string.saving_source else R.string.save_source), {
                val minutes = shift.trim().toIntOrNull()
                if (minutes == null || link.isNotBlank()) invalid = true else {
                    invalid = false
                    val resolvedName = name.ifBlank {
                        runCatching { android.net.Uri.parse(endpoint).host }.getOrNull().orEmpty()
                    }
                    onSave(resolvedName, Connection(endpoint, username, password, mac, portalKey, agent, epg,
                        serial, device1, device2, signature, format, minutes), live, movies, series)
                }
            }, enabled = !busy)
        }
        Spacer(Modifier.height(10.dp))
    }
}
