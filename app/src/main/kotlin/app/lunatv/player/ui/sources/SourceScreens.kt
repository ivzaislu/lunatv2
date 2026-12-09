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
import app.lunatv.player.data.PlaylistSort
import app.lunatv.core.PlaylistGroupPolicy
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.VodCategorySummary
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.ui.settings.SettingsLocalBack
import app.lunatv.player.ui.settings.SettingChoice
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

internal enum class SourceEditSection { ALL, NAME, CONNECTION, GUIDE, AGENT, CONTENT }
internal enum class PlaylistSettingsChild { GROUPS, TMDB }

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
    var confirming by remember(selected) { mutableStateOf(false) }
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
                SettingsHeading(stringResource(R.string.playlists))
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
        LaunchedEffect(selected, ordered.map { it.id }) {
            val index = ordered.indexOfFirst { it.id == lastSelected }.coerceAtLeast(0)
            if (ordered.isNotEmpty()) list.scrollToItem(index)
            repeat(10) { withFrameNanos {}; if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect }
        }
        return
    }

    SettingsLocalBack(child == null) {
        if (confirming) confirming = false else onSelect(null)
    }
    if (child == PlaylistSettingsChild.GROUPS) {
        PlaylistGroupsScreen(source) { returnChild = child; onChild(null) }
        return
    }
    if (child == PlaylistSettingsChild.TMDB) {
        SourceTmdbPolicyScreen(source) { returnChild = child; onChild(null) }
        return
    }
    val saved = catalogs.firstOrNull { it.sourceId == source.id }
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
    val entry = remember(source.id) { FocusRequester() }
    val target = when {
        importing -> "import"
        checking -> "check"
        returnChild == PlaylistSettingsChild.GROUPS -> "groups"
        returnChild == PlaylistSettingsChild.TMDB -> "tmdb"
        returnSection != SourceEditSection.ALL -> returnSection.name
        operationBusy -> if (source.loadLive && source.kind != SourceKind.VPORTAL) "groups" else "tmdb"
        else -> "enable"
    }
    fun focusFor(id: String) = if (target == id) Modifier.focusRequester(entry) else Modifier
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        item {
            Text(stringResource(source.kind.label()) + " · " + summary(source, saved),
                modifier = Modifier.padding(horizontal = D.PanelPadding), color = C.Secondary, style = T.MenuValue)
            SettingRow(stringResource(R.string.playlist_enable), { onToggle(source) }, focusFor("enable"),
                checked = source.enabled, enabled = !operationBusy)
            SettingRow(stringResource(R.string.source_name), { onEdit(source, SourceEditSection.NAME) },
                focusFor(SourceEditSection.NAME.name), value = source.name, enabled = !operationBusy)
            SettingRow(stringResource(R.string.source_address), { onEdit(source, SourceEditSection.CONNECTION) },
                focusFor(SourceEditSection.CONNECTION.name), value = safeAddress ?: "—", enabled = !operationBusy)
            if (source.kind != SourceKind.VPORTAL) {
                SettingRow(stringResource(R.string.playlist_epg_sources), { onEdit(source, SourceEditSection.GUIDE) },
                    focusFor(SourceEditSection.GUIDE.name), value = stringResource(if (connection?.epgUrl.isNullOrBlank()) R.string.playlist_epg_auto else R.string.playlist_epg_configured),
                    enabled = !operationBusy)
                SettingChoice<ChannelLogoSource?>(stringResource(R.string.settings_logo_source),
                    listOf(null) + ChannelLogoSource.entries, logoOverrides[source.id], title = { value ->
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
                SettingRow("User-Agent", { onEdit(source, SourceEditSection.AGENT) },
                    focusFor(SourceEditSection.AGENT.name), value = stringResource(if (connection?.userAgent.isNullOrBlank()) R.string.playlist_not_set else R.string.playlist_configured),
                    enabled = !operationBusy)
                SettingRow(stringResource(R.string.playlist_manage_groups), { onChild(PlaylistSettingsChild.GROUPS) },
                    focusFor("groups"), enabled = source.loadLive)
            }
            SettingRow(stringResource(R.string.content_selection), { onEdit(source, SourceEditSection.CONTENT) },
                focusFor(SourceEditSection.CONTENT.name), value = listOfNotNull(
                    stringResource(R.string.nav_tv).takeIf { source.loadLive },
                    stringResource(R.string.nav_movies).takeIf { source.loadMovies },
                    stringResource(R.string.nav_series).takeIf { source.loadSeries }).joinToString(" · "), enabled = !operationBusy)
            if (source.loadMovies || source.loadSeries)
                SettingRow(stringResource(R.string.tmdb_source_policy), { onChild(PlaylistSettingsChild.TMDB) }, focusFor("tmdb"))
            SettingsHeading(stringResource(R.string.playlist_updates))
            Text(stringResource(status(source, saved)), color = C.Secondary, style = T.MenuValue)
            if (source.kind != SourceKind.VPORTAL) {
                if (source.loadLive) SettingRow(stringResource(if (importing) R.string.cancel else R.string.playlist_update),
                    { if (importing) onCancelCheck() else onImport(source) },
                    focusFor("import"), enabled = importing || (!operationBusy && source.enabled))
                SettingRow(stringResource(if (checking) R.string.cancel else R.string.playlist_check),
                    { if (checking) onCancelCheck() else onCheck(source) },
                    focusFor("check"), enabled = checking || (!operationBusy && source.enabled))
            }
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
            SettingRow(stringResource(R.string.delete_source), { confirming = true }, enabled = !operationBusy)
            if (confirming) {
                Text(stringResource(R.string.confirm_delete, source.name), color = C.Text)
                SettingRow(stringResource(R.string.delete_source), { onDelete(source) {
                    onSelect(null)
                    change { graph.tmdb.removeSourcePolicy(source.id); settings.removePlaylistGroups(source.id) }
                } }, enabled = !operationBusy)
                SettingRow(stringResource(R.string.cancel), { confirming = false })
            }
        }
    }
    LaunchedEffect(source.id, child, returnSection) {
        repeat(10) { withFrameNanos {}; if (runCatching { val result: Any? = entry.requestFocus(); result != false }.getOrDefault(false)) return@LaunchedEffect }
    }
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
                  secret: Boolean = false, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(D.ListLabelGap)) {
        Text(label, color = C.Secondary, style = T.MenuValue)
        BasicTextField(
            value = value, onValueChange = { if (it.length <= 8192) onChange(it) },
            enabled = enabled, singleLine = true,
            textStyle = T.FieldValue.copy(color = C.Text),
            cursorBrush = SolidColor(C.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = modifier.fillMaxWidth().lunaFocusFrame(RoundedCornerShape(7.dp), enabled = enabled, idleColor = C.Divider)
                .background(C.Surface, D.ButtonShape).padding(D.PanelPadding),
        )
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
    var movies by remember(source?.id, kind) { mutableStateOf(source?.loadMovies ?: true) }
    var series by remember(source?.id, kind) { mutableStateOf(source?.loadSeries ?: true) }
    var advanced by remember(source?.id, kind) { mutableStateOf(false) }
    var link by remember(source?.id, kind) { mutableStateOf("") }
    var invalid by remember(source?.id, kind) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
        if (section == SourceEditSection.ALL || section == SourceEditSection.NAME)
            Field(stringResource(R.string.source_name), name, { name = it }, Modifier.focusRequester(first), enabled = !busy)
        if ((section == SourceEditSection.ALL || section == SourceEditSection.CONNECTION) &&
            (kind == SourceKind.VPORTAL || kind == SourceKind.XTREAM)) {
            Field(stringResource(R.string.full_link), link, { link = it }, secret = true, enabled = !busy)
            TvButton(stringResource(R.string.import_link), {
                try {
                    val parsed = if (kind == SourceKind.VPORTAL) ConnectionLinks.vportal(link) else ConnectionLinks.xtream(link)
                    endpoint = parsed.endpoint; username = parsed.username; password = parsed.password
                    portalKey = parsed.portalKey; link = ""; invalid = false
                } catch (_: IllegalArgumentException) { invalid = true }
            }, enabled = !busy && link.isNotBlank())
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
        if (kind != SourceKind.VPORTAL) {
            SettingRow(stringResource(R.string.advanced_options), { advanced = !advanced },
                symbol = if (advanced) "⌃" else "›", enabled = !busy)
            if (advanced) {
                Field("User-Agent", agent, { agent = it }, enabled = !busy)
                Field(stringResource(R.string.epg_address), epg, { epg = it }, secret = true, enabled = !busy)
                Field(stringResource(R.string.epg_shift), shift, { shift = it }, enabled = !busy)
                if (kind == SourceKind.XTREAM) SettingChoice(stringResource(R.string.playlist_stream_format), listOf("AUTO", "TS", "HLS"), format,
                    title = { it }) { if (!busy) format = it }
                if (kind == SourceKind.STALKER) {
                    Field("Serial Number", serial, { serial = it }, enabled = !busy)
                    Field("Device ID 1", device1, { device1 = it }, enabled = !busy)
                    Field("Device ID 2", device2, { device2 = it }, enabled = !busy)
                    Field("Signature", signature, { signature = it }, secret = true, enabled = !busy)
                    Field(stringResource(R.string.source_username), username, { username = it }, enabled = !busy)
                    Field(stringResource(R.string.source_password), password, { password = it }, secret = true, enabled = !busy)
                }
            }
        }
        }
        if (section == SourceEditSection.GUIDE) {
            Field(stringResource(R.string.epg_address), epg, { epg = it }, Modifier.focusRequester(first), secret = true, enabled = !busy)
            Field(stringResource(R.string.epg_shift), shift, { shift = it }, enabled = !busy)
        }
        if (section == SourceEditSection.AGENT)
            Field("User-Agent", agent, { agent = it }, Modifier.focusRequester(first), enabled = !busy)
        if (section == SourceEditSection.ALL || section == SourceEditSection.CONTENT) {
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
                if (minutes == null) invalid = true else {
                    invalid = false
                    onSave(name, Connection(endpoint, username, password, mac, portalKey, agent, epg,
                        serial, device1, device2, signature, format, minutes), live, movies, series)
                }
            }, enabled = !busy)
        }
        Spacer(Modifier.height(10.dp))
    }
}
