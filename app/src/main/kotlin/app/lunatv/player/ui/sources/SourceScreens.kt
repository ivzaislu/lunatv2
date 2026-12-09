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

@Composable
private fun ErrorLine(error: SourceError?) {
    if (error != null) Text(stringResource(if (error == SourceError.INVALID) R.string.source_invalid else R.string.source_storage_error),
        color = C.Text, fontSize = 14.sp)
}

@Composable
internal fun SourceList(sources: List<Source>, busy: Boolean, error: SourceError?,
                        onAdd: () -> Unit, onEdit: (Source) -> Unit, onToggle: (Source) -> Unit,
                        onDelete: (Source, () -> Unit) -> Unit,
                        checks: Map<String, SourceCheck>, onCheck: (Source) -> Unit, onCancelCheck: () -> Unit,
                        catalogs: List<CatalogSummary>, onImport: (Source) -> Unit, progress: ImportProgress? = null) {
    DisposableEffect(Unit) { onDispose { onCancelCheck() } }
    var selected by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val tmdbEntry = remember { FocusRequester() }
    val sourceList = rememberLazyListState()
    var tmdbSource by remember { mutableStateOf<String?>(null) }
    var restoreTmdb by remember { mutableStateOf(false) }
    val tmdb = (LocalContext.current.applicationContext as LunaApplication).graph.tmdb
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    val configuredSource = sources.firstOrNull { it.id == tmdbSource }
    if (configuredSource != null) {
        SourceTmdbPolicyScreen(configuredSource) { tmdbSource = null; restoreTmdb = true }
        return
    }
    LaunchedEffect(restoreTmdb, selected) {
        if (restoreTmdb) {
            val index = sources.indexOfFirst { it.id == selected }
            if (index >= 0) sourceList.scrollToItem(index + 1)
            repeat(10) {
                withFrameNanos {}
                if (runCatching { val result: Any? = tmdbEntry.requestFocus(); result != false }.getOrDefault(false)) {
                    restoreTmdb = false
                    return@LaunchedEffect
                }
            }
            restoreTmdb = false
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = sourceList, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(R.string.source_check_hint), color = C.Secondary, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            SettingRow(stringResource(R.string.add_source), onAdd, Modifier.focusRequester(first), symbol = "+", enabled = !busy)
            ErrorLine(error)
        }
        items(sources, key = { it.id }) { source ->
            Column(Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(10.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingRow(source.name, { selected = if (selected == source.id) null else source.id; confirming = null },
                    value = stringResource(source.kind.label()), symbol = if (selected == source.id) "⌃" else "›",
                    selected = selected == source.id, enabled = !busy)
                Text(stringResource(source.kind.label()) + " · " +
                    stringResource(if (source.enabled) R.string.source_enabled else R.string.source_disabled) +
                    " · " + stringResource(when (checks[source.id]?.phase) {
                        CheckPhase.CHECKING -> if (checks[source.id]?.mode == CheckMode.IMPORT) R.string.source_import_running else R.string.source_check_running
                        CheckPhase.VERIFIED -> if (source.kind == SourceKind.XTREAM && checks[source.id]?.mode == CheckMode.CHECK) R.string.xtream_check_verified
                            else if (source.kind == SourceKind.STALKER && checks[source.id]?.mode == CheckMode.CHECK) R.string.stalker_check_verified
                            else if (checks[source.id]?.mode == CheckMode.IMPORT) R.string.source_import_done else R.string.source_check_verified
                        CheckPhase.PARTIAL -> if (checks[source.id]?.mode == CheckMode.IMPORT) R.string.source_import_partial else R.string.source_check_partial
                        CheckPhase.ERROR -> if (checks[source.id]?.mode == CheckMode.IMPORT) R.string.source_import_error else R.string.source_check_error
                        null -> R.string.unverified
                    }), color = C.Secondary, fontSize = 13.sp)
                if (selected == source.id) {
                    val check = checks[source.id]
                    catalogs.firstOrNull { it.sourceId == source.id }?.let { saved ->
                        Text(stringResource(R.string.source_import_saved, saved.entries, saved.skipped),
                            color = C.Secondary, fontSize = 13.sp)
                    }
                    if (source.kind == SourceKind.M3U) {
                        Text(stringResource(R.string.source_import_hint), color = C.Secondary, fontSize = 13.sp)
                        val importing = check?.phase == CheckPhase.CHECKING && check.mode == CheckMode.IMPORT
                        val checking = check?.phase == CheckPhase.CHECKING && !importing
                        TvButton(stringResource(if (importing) R.string.cancel else R.string.source_import_action),
                            { if (importing) onCancelCheck() else onImport(source) },
                            enabled = !busy && !checking)
                        TvButton(stringResource(if (checking) R.string.cancel else R.string.source_check_action),
                            { if (checking) onCancelCheck() else onCheck(source) },
                            enabled = !busy && !importing)
                        progress?.takeIf { it.sourceId == source.id && check?.mode == CheckMode.IMPORT }?.let { p ->
                            val stage = stringResource(when (p.stage) {
                                ImportStage.CONNECTING -> R.string.import_connecting
                                ImportStage.PROCESSING -> R.string.import_processing
                                ImportStage.PUBLISHING -> R.string.import_publishing
                                ImportStage.DONE -> R.string.source_import_done
                                ImportStage.FAILED -> R.string.source_import_error
                            })
                            Text(stage, color = C.Accent, fontSize = 13.sp)
                            Text(stringResource(R.string.import_progress, p.entries, p.bytes / 1048576.0),
                                color = C.Text, fontSize = 13.sp)
                            Text(stringResource(R.string.import_timings, p.elapsedMs / 1000.0,
                                p.encryptionMs / 1000.0, p.storageMs / 1000.0),
                                color = C.Secondary, fontSize = 12.sp)
                        }
                        check?.counts?.let { counts ->
                            Text(stringResource(R.string.source_check_counts, counts.entries, counts.skipped, counts.unsupported),
                                color = C.Secondary, fontSize = 13.sp)
                        }
                        check?.failure?.let { failure ->
                            Text(stringResource(when (failure) {
                                CheckFailure.STORAGE -> R.string.source_storage_error
                                CheckFailure.ACCESS -> R.string.source_check_access_error
                                CheckFailure.NETWORK -> R.string.source_check_network_error
                                CheckFailure.PLAYLIST -> R.string.source_check_playlist_error
                                CheckFailure.LIMIT -> R.string.source_check_limit_error
                            }), color = C.Text, fontSize = 13.sp)
                        }
                        check?.httpCode?.let { Text("HTTP $it", color = C.Secondary, fontSize = 12.sp) }
                        check?.detail?.let { detail ->
                            Text(if (detail == "HLS_MANIFEST") stringResource(R.string.import_hls_manifest) else detail,
                                color = C.Secondary, fontSize = 12.sp)
                        }
                    }
                    if (source.kind == SourceKind.XTREAM) {
                        Text(stringResource(R.string.xtream_check_hint), color = C.Secondary, fontSize = 13.sp)
                        val importing = check?.phase == CheckPhase.CHECKING && check.mode == CheckMode.IMPORT
                        val checking = check?.phase == CheckPhase.CHECKING && !importing
                        if (source.loadLive) TvButton(stringResource(if (importing) R.string.cancel else R.string.source_import_action),
                            { if (importing) onCancelCheck() else onImport(source) }, enabled = !busy && !checking)
                        TvButton(stringResource(if (checking) R.string.cancel else R.string.source_check_action),
                            { if (checking) onCancelCheck() else onCheck(source) }, enabled = !busy && !importing)
                        progress?.takeIf { it.sourceId == source.id && importing }?.let {
                            Text(stringResource(R.string.xtream_import_count, it.entries), color = C.Text, fontSize = 13.sp)
                        }
                        check?.counts?.let {
                            Text(stringResource(R.string.xtream_import_count, it.entries), color = C.Text, fontSize = 13.sp)
                        }
                        check?.failure?.let { failure ->
                            Text(stringResource(when (failure) {
                                CheckFailure.STORAGE -> R.string.source_storage_error
                                CheckFailure.ACCESS -> R.string.source_check_access_error
                                CheckFailure.NETWORK -> R.string.source_check_network_error
                                else -> R.string.xtream_check_response_error
                            }), color = C.Text, fontSize = 13.sp)
                        }
                    }
                    if (source.kind == SourceKind.STALKER) {
                        Text(stringResource(R.string.stalker_check_hint), color = C.Secondary, fontSize = 13.sp)
                        val importing = check?.phase == CheckPhase.CHECKING && check.mode == CheckMode.IMPORT
                        val checking = check?.phase == CheckPhase.CHECKING && !importing
                        if (source.loadLive) TvButton(stringResource(if (importing) R.string.cancel else R.string.source_import_action),
                            { if (importing) onCancelCheck() else onImport(source) },
                            enabled = !busy && source.enabled && !checking)
                        TvButton(stringResource(if (checking) R.string.cancel else R.string.source_check_action),
                            { if (checking) onCancelCheck() else onCheck(source) },
                            enabled = !busy && source.enabled && !importing)
                        progress?.takeIf { it.sourceId == source.id && importing }?.let {
                            Text(stringResource(R.string.xtream_import_count, it.entries), color = C.Text, fontSize = 13.sp)
                        }
                        check?.counts?.let {
                            Text(stringResource(R.string.xtream_import_count, it.entries), color = C.Text, fontSize = 13.sp)
                        }
                        check?.failure?.let { failure ->
                            Text(stringResource(when (failure) {
                                CheckFailure.STORAGE -> R.string.source_storage_error
                                CheckFailure.ACCESS -> R.string.source_check_access_error
                                CheckFailure.NETWORK -> R.string.source_check_network_error
                                else -> R.string.stalker_check_response_error
                            }), color = C.Text, fontSize = 13.sp)
                        }
                    }
                    if (source.loadMovies || source.loadSeries) {
                        SettingRow(stringResource(R.string.tmdb_source_policy),
                            { tmdbSource = source.id }, Modifier.focusRequester(tmdbEntry), enabled = !busy)
                    }
                    TvButton(stringResource(R.string.edit_source), { onEdit(source) }, enabled = !busy)
                    TvButton(stringResource(if (source.enabled) R.string.disable_source else R.string.enable_source), { onToggle(source) }, enabled = !busy)
                    TvButton(stringResource(R.string.delete_source), { confirming = source.id }, enabled = !busy)
                    if (confirming == source.id) {
                        Text(stringResource(R.string.confirm_delete, source.name), color = C.Text)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvButton(stringResource(R.string.delete_source), { onDelete(source) {
                                confirming = null; selected = null
                                scope.launch {
                                    try { tmdb.removeSourcePolicy(source.id) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { /* orphaned non-secret settings are harmless */ }
                                }
                            } }, enabled = !busy)
                            TvButton(stringResource(R.string.cancel), { confirming = null }, enabled = !busy)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
                  secret: Boolean = false, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = C.Secondary, fontSize = 13.sp)
        BasicTextField(
            value = value, onValueChange = { if (it.length <= 8192) onChange(it) },
            enabled = enabled, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(C.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = modifier.fillMaxWidth().lunaFocusFrame(RoundedCornerShape(7.dp), enabled = enabled, idleColor = C.Divider)
                .background(C.Surface, RoundedCornerShape(7.dp)).padding(12.dp),
        )
    }
}

@Composable
internal fun SourceForm(kind: SourceKind, editing: SourceEdit?, busy: Boolean, error: SourceError?,
                        first: FocusRequester,
                        onSave: (String, Connection, Boolean, Boolean, Boolean) -> Unit, onBack: () -> Unit) {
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
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(kind.label()), color = C.Text, fontSize = 24.sp)
        Text(stringResource(R.string.sources_unverified), color = C.Secondary, fontSize = 13.sp)
        Field(stringResource(R.string.source_name), name, { name = it }, Modifier.focusRequester(first), enabled = !busy)
        if (kind == SourceKind.VPORTAL || kind == SourceKind.XTREAM) {
            Field(stringResource(R.string.full_link), link, { link = it }, secret = true, enabled = !busy)
            TvButton(stringResource(R.string.import_link), {
                try {
                    val parsed = if (kind == SourceKind.VPORTAL) ConnectionLinks.vportal(link) else ConnectionLinks.xtream(link)
                    endpoint = parsed.endpoint; username = parsed.username; password = parsed.password
                    portalKey = parsed.portalKey; link = ""; invalid = false
                } catch (_: IllegalArgumentException) { invalid = true }
            }, enabled = !busy && link.isNotBlank())
        }
        Field(stringResource(R.string.source_address), endpoint, { endpoint = it }, secret = true, enabled = !busy)
        if (kind == SourceKind.XTREAM) {
            Field(stringResource(R.string.source_username), username, { username = it }, enabled = !busy)
            Field(stringResource(R.string.source_password), password, { password = it }, secret = true, enabled = !busy)
        }
        if (kind == SourceKind.STALKER) Field("MAC", mac, { mac = it.uppercase() }, enabled = !busy)
        if (kind == SourceKind.VPORTAL) Field(stringResource(R.string.portal_key), portalKey, { portalKey = it }, secret = true, enabled = !busy)
        if (kind != SourceKind.VPORTAL) {
            TvButton(stringResource(R.string.advanced_options), { advanced = !advanced }, selected = advanced, enabled = !busy)
            if (advanced) {
                Field("User-Agent", agent, { agent = it }, enabled = !busy)
                Field(stringResource(R.string.epg_address), epg, { epg = it }, secret = true, enabled = !busy)
                Field(stringResource(R.string.epg_shift), shift, { shift = it }, enabled = !busy)
                if (kind == SourceKind.XTREAM) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("AUTO", "TS", "HLS").forEach { value ->
                        TvButton(value, { format = value }, selected = format == value, enabled = !busy)
                    }
                }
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
        Text(stringResource(R.string.content_selection), color = C.Secondary)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (kind != SourceKind.VPORTAL) TvButton(stringResource(R.string.nav_tv), { live = !live }, selected = live, enabled = !busy)
            TvButton(stringResource(R.string.nav_movies), { movies = !movies }, selected = movies, enabled = !busy)
            TvButton(stringResource(R.string.nav_series), { series = !series }, selected = series, enabled = !busy)
        }
        if (invalid) ErrorLine(SourceError.INVALID)
        ErrorLine(error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(if (busy) R.string.saving_source else R.string.save_source), {
                val minutes = shift.trim().toIntOrNull()
                if (minutes == null) invalid = true else {
                    invalid = false
                    onSave(name, Connection(endpoint, username, password, mac, portalKey, agent, epg,
                        serial, device1, device2, signature, format, minutes), live, movies, series)
                }
            }, enabled = !busy)
            TvButton(stringResource(R.string.cancel), onBack, enabled = !busy)
        }
        Spacer(Modifier.height(10.dp))
    }
}
