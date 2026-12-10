package app.lunatv.player.ui.settings

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.os.Debug
import android.view.KeyEvent as NativeKey
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import app.lunatv.core.PlaybackPreferences
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.CatalogSummary
import app.lunatv.player.data.CatalogIndexCache
import app.lunatv.player.data.EpgWindowCache
import app.lunatv.player.data.ImportProgress
import app.lunatv.player.data.ImportStage
import app.lunatv.player.data.artwork.LogoEvent
import app.lunatv.player.data.artwork.LogoSource
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.FfmpegAudioSupport
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.lunaFocusFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

@Composable
internal fun DiagnosticMetric(label: String, value: String) {
    // Read-only focus targets let a D-pad scroll long diagnostic pages.
    // No action/checkbox semantics and no focus in a hidden settings page.
    val visible = LocalSettingsPageVisible.current
    Column(Modifier.fillMaxWidth().lunaFocusFrame(enabled = visible).focusable(enabled = visible)
        .padding(horizontal = D.PanelPadding, vertical = D.ListRowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(D.ListLabelGap)) {
        Text(label, color = C.Secondary, style = T.MenuValue)
        Text(value, color = C.Text, style = T.MenuLabel)
    }
}

@Composable
private fun Metric(label: String, value: String) = DiagnosticMetric(label, value)

@Composable
private fun Metric(label: Int, value: String) = DiagnosticMetric(stringResource(label), value)

@Composable
private fun bytesLabel(bytes: Long): String = stringResource(R.string.diag_mib, bytes.coerceAtLeast(0) / 1_048_576L)

@Composable
private fun FirstFocus(first: FocusRequester) {
    val visible = LocalSettingsPageVisible.current
    var requested by remember(first) { mutableStateOf(false) }
    LaunchedEffect(first, visible) {
        if (!visible || requested) return@LaunchedEffect
        repeat(10) {
            withFrameNanos {}
            if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false)) {
                requested = true
                return@LaunchedEffect
            }
        }
    }
}

/** Manual snapshots, plus one refresh on entry. No monitoring while the page is hidden.
 * The refresh row stays present and focusable even while a read is running. */
@Composable
private fun <T> SnapshotPage(first: FocusRequester, load: suspend () -> T,
                            content: @Composable (T) -> Unit) {
    var request by remember { mutableIntStateOf(0) }
    var value by remember { mutableStateOf<T?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val visible = LocalSettingsPageVisible.current
    val currentLoad by rememberUpdatedState(load)
    LaunchedEffect(request, visible) {
        if (!visible) return@LaunchedEffect
        loading = true
        failed = false
        try { value = currentLoad() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = null; failed = true }
        finally { loading = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingRow(stringResource(R.string.diag_refresh), { if (!loading) request++ },
            Modifier.focusRequester(first))
        if (loading) Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        if (failed) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, style = T.MenuValue)
        value?.let { content(it) }
    }
    FirstFocus(first)
}

private data class DeviceSnapshot(val ram: Long, val processors: Int, val heapLimit: Long)

@Composable
internal fun DeviceDiagnosticsScreen(first: FocusRequester) {
    val context = LocalContext.current
    val display = LocalView.current.display
    SnapshotPage(first, load = {
        withContext(Dispatchers.IO) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            DeviceSnapshot(mem.totalMem, Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory())
        }
    }) { info ->
        Metric(R.string.diag_model, listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" "))
        Metric("Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
        Metric("ABI", Build.SUPPORTED_ABIS.joinToString(" · ").ifBlank { "—" })
        Metric(R.string.diag_processors, info.processors.toString())
        Metric(R.string.diag_ram_total, bytesLabel(info.ram))
        Metric(R.string.diag_heap_limit, bytesLabel(info.heapLimit))
        Metric(R.string.diag_screen_mode, display?.mode?.let {
            "${it.physicalWidth} × ${it.physicalHeight} · ${it.refreshRate} Hz"
        } ?: "—")
    }
}

private data class MemorySnapshot(val pss: Long, val heapUsed: Long, val heapMax: Long,
                                  val total: Long, val available: Long, val cache: Int, val cacheMax: Int,
                                  val lowMemory: Boolean, val index: CatalogIndexCache.Stats,
                                  val epg: EpgWindowCache.Stats, val artwork: app.lunatv.player.data.artwork.ArtworkCacheUsage,
                                  val epgDisk: app.lunatv.player.data.EpgDiskSnapshot?)

@Composable
internal fun MemoryDiagnosticsScreen(first: FocusRequester) {
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    SnapshotPage(first, load = {
        withContext(Dispatchers.IO) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val process = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val runtime = Runtime.getRuntime()
            val cache = graph.artwork.cacheUsage()
            MemorySnapshot(process.totalPss.toLong() * 1024L,
                runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(), mem.totalMem, mem.availMem,
                cache.bytes, cache.maxBytes, mem.lowMemory, graph.catalogReader.indexStats(), graph.epgCache.windowStats(), cache,
                graph.epgCache.diskDiagnostics(context.getDatabasePath("luna-epg.db")))
        }
    }) { info ->
        Metric(R.string.diag_pss, bytesLabel(info.pss))
        Metric(R.string.diag_heap, bytesLabel(info.heapUsed) + " / " + bytesLabel(info.heapMax))
        Metric(R.string.diag_ram_available, bytesLabel(info.available) + " / " + bytesLabel(info.total))
        Metric(R.string.diag_artwork_cache, bytesLabel(info.cache.toLong()) + " / " + bytesLabel(info.cacheMax.toLong()))
        Metric(R.string.diag_memory_pressure, stringResource(if (info.lowMemory) R.string.diag_low else R.string.diag_normal))
        Metric(R.string.diag_artwork_disk, bytesLabel(info.artwork.diskBytes) + " / " + bytesLabel(info.artwork.diskMaxBytes))
        Metric(R.string.diag_artwork_disk_hits, info.artwork.diskHits.toString())
        Metric(R.string.diag_artwork_network, info.artwork.networkRequests.toString())
        for ((title, work) in listOf(R.string.nav_tv to info.artwork.live, R.string.nav_movies to info.artwork.vod)) {
            SettingsHeading(stringResource(if (title == R.string.nav_tv) R.string.diag_artwork_live else R.string.diag_artwork_vod))
            Metric(R.string.diag_artwork_ram_returns, work.ramReturns.toString())
            Metric(R.string.diag_artwork_network, work.httpStarts.toString())
            Metric(R.string.diag_artwork_decodes, "${work.decodeSuccesses} / ${work.decodeAttempts}")
            Metric(R.string.diag_artwork_decode_ms, work.decodeMs.toString())
        }
        Metric(R.string.diag_index_ram_hits, info.index.ramHits.toString())
        Metric(R.string.diag_index_disk_hits, info.index.diskHits.toString())
        Metric(R.string.diag_index_builds, info.index.builds.toString())
        Metric(R.string.diag_index_last_ms, info.index.lastMs.toString())
        Metric(R.string.diag_epg_window_hits, info.epg.hits.toString())
        Metric(R.string.diag_epg_window_ram, bytesLabel(info.epg.bytes))
        SettingsHeading(stringResource(R.string.diag_epg_disk))
        val disk = info.epgDisk
        if (disk == null) Text(stringResource(R.string.diag_epg_disk_unavailable), color = C.Secondary, style = T.MenuValue)
        else {
            Metric(R.string.diag_epg_db_file, bytesLabel(disk.fileBytes))
            Metric(R.string.diag_epg_wal, bytesLabel(disk.walBytes))
            Metric(R.string.diag_epg_pages, "${disk.pages} × ${disk.pageSize} B")
            Metric(R.string.diag_epg_free_pages, "${disk.freePages} · " + bytesLabel(disk.freeBytes) + " (${disk.freePercent}%)")
            Metric(R.string.diag_epg_occupied_pages, bytesLabel(disk.occupiedBytes))
            Metric(R.string.diag_epg_entries, disk.knownEntries.toString() + if (disk.unknownCounts > 0) " + ?" else "")
            Metric(R.string.diag_epg_snapshots, "${disk.snapshots} / ${disk.unknownCounts}")
            Metric(R.string.diag_epg_retired, disk.retired.toString())
            Metric(R.string.diag_epg_auto_vacuum, disk.autoVacuum.toString())
            Metric(R.string.diag_epg_disk_available, bytesLabel(disk.availableBytes))
        }
        Text(stringResource(R.string.diag_memory_hint), color = C.Secondary, style = T.MenuValue)
    }
}

private data class DecoderRow(val mime: String, val names: List<String>)

@Composable
internal fun PlaybackDiagnosticsScreen(prefs: PlaybackPreferences, onPlayback: (PlaybackLaunch) -> Unit,
                                       first: FocusRequester) {
    val display = LocalView.current.display
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsPageLink(stringResource(R.string.test_playback), Modifier.focusRequester(first)) { input ->
            val navigator = LocalSettingsPages.current
            PlaybackTestScreen(prefs, onPlayback, input) { navigator.pop() }
        }
        SettingsPageLink(stringResource(R.string.diag_decoders)) { input -> DecoderDiagnosticsScreen(input) }
        Metric("Media3", androidx.media3.common.MediaLibraryInfo.VERSION)
        Metric("FFmpeg", remember { FfmpegAudioSupport.version() } ?: stringResource(R.string.decoder_unavailable))
        SettingsHeading(stringResource(R.string.diag_display_modes))
        val modes = display?.supportedModes.orEmpty()
        if (modes.isEmpty()) Text("—", color = C.Secondary, style = T.MenuValue)
        modes.forEach { mode -> Metric("${mode.physicalWidth} × ${mode.physicalHeight}", "${mode.refreshRate} Hz") }
    }
    FirstFocus(first)
}

@Composable
private fun DecoderDiagnosticsScreen(first: FocusRequester) {
    SnapshotPage(first, load = {
        withContext(Dispatchers.IO) {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
            val types = listOf("video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01",
                "video/mpeg2", "audio/mp4a-latm", "audio/ac3", "audio/eac3", "audio/vnd.dts",
                "audio/vnd.dts.hd", "audio/true-hd", "audio/mpeg", "audio/flac", "audio/opus")
            types.map { mime -> DecoderRow(mime, codecs.filter { c ->
                c.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }.map { c ->
                c.name + if (Build.VERSION.SDK_INT >= 29) {
                    when { c.isHardwareAccelerated -> " · HW"; c.isSoftwareOnly -> " · SW"; else -> "" }
                } else ""
            }.distinct()) }
        }
    }) { rows ->
        Text(stringResource(R.string.diag_decoders_hint), color = C.Secondary, style = T.MenuValue)
        rows.forEach { row ->
            if (row.names.isEmpty()) Metric(row.mime, stringResource(R.string.decoder_unavailable))
            else row.names.forEach { name -> Metric(row.mime, name) }
        }
    }
}

/** Existing importer progress and saved catalog/VOD summary only, no provider calls. */
@Composable
internal fun PlaylistDiagnosticsScreen(catalogs: List<CatalogSummary>, progress: ImportProgress?,
                                       first: FocusRequester) {
    DiagnosticSources(first, liveOnly = false) { source, input ->
        PlaylistDiagnosticDetail(source, catalogs.firstOrNull { it.sourceId == source.id },
            progress?.takeIf { it.sourceId == source.id }, input)
    }
}

@Composable
private fun DiagnosticSources(first: FocusRequester, liveOnly: Boolean,
                              detail: @Composable (Source, FocusRequester) -> Unit) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val current by graph.sources.sources.collectAsStateWithLifecycle(initialValue = null)
    val rows = current?.filter { !liveOnly || (it.loadLive && it.kind != SourceKind.VPORTAL) }
    if (rows == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize().focusRequester(first).focusable()) {
            Text(stringResource(R.string.diag_no_playlists), color = C.Secondary, style = T.MenuValue)
        }
        FirstFocus(first)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        itemsIndexed(rows, key = { _, source -> source.id }) { index, source ->
            SettingsPageLink(source.name, Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                value = stringResource(if (source.enabled) R.string.source_enabled else R.string.source_disabled)) { input ->
                detail(source, input)
            }
        }
    }
    FirstFocus(first)
}

private data class PlaylistDiagnosticSnapshot(val vod: Long?, val series: Long?)

@Composable
private fun PlaylistDiagnosticDetail(source: Source, catalog: CatalogSummary?, progress: ImportProgress?,
                                     first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    SnapshotPage(first, load = {
        val revisions = graph.sources.summarySources.first().filter { it.id == source.id }
        val pair = graph.vodCategories.peek(revisions)[source.id]
        PlaylistDiagnosticSnapshot(pair?.first?.endpointCounts?.get("vod"),
            pair?.second?.endpointCounts?.get("series"))
    }) { counts ->
        if (source.loadLive) {
            Metric(R.string.diag_catalog_status, stringResource(when {
                catalog?.partial == true -> R.string.playlist_partial_saved
                catalog != null -> R.string.source_import_done
                else -> R.string.unverified
            }))
            Text(stringResource(R.string.playlist_channels, catalog?.entries?.toString() ?: "—"),
                color = C.Text, style = T.MenuLabel)
            catalog?.let {
                Metric(R.string.diag_skipped, it.skipped.toString())
                Metric(R.string.diag_unsupported, it.unsupported.toString())
            }
        }
        if (source.kind != SourceKind.M3U && source.loadMovies)
            Text(stringResource(if (source.kind == SourceKind.STALKER) R.string.vod_summary_vod_rows
                else R.string.playlist_movies, counts.vod?.toString() ?: "—"), color = C.Text, style = T.MenuLabel)
        if (source.kind != SourceKind.M3U && source.loadSeries)
            Text(stringResource(if (source.kind == SourceKind.STALKER) R.string.vod_summary_series_rows
                else R.string.playlist_series, counts.series?.toString() ?: "—"), color = C.Text, style = T.MenuLabel)
        Metric(R.string.diag_import_session, progress?.let { stringResource(when (it.stage) {
            ImportStage.CONNECTING, ImportStage.PROCESSING, ImportStage.PUBLISHING -> R.string.source_import_running
            ImportStage.DONE -> if (it.failure != null) R.string.playlist_partial_saved else R.string.source_import_done
            ImportStage.FAILED -> R.string.source_import_error
        }) } ?: "—")
        progress?.let {
            Metric(R.string.diag_import_duration, stringResource(R.string.diag_seconds, it.elapsedMs / 1000L))
            Metric(R.string.diag_import_entries, it.entries.toString())
            it.failedPage?.let { page -> Text(stringResource(R.string.playlist_failed_page, page,
                it.failure?.name.orEmpty()), color = C.Secondary, style = T.MenuValue) }
            if (it.failedPage == null) it.failure?.let { reason -> Metric(R.string.diag_import_error, reason.name) }
        }
        Text(stringResource(R.string.diag_playlist_hint), color = C.Secondary, style = T.MenuValue)
    }
}

@Composable
internal fun LogoDiagnosticsScreen(first: FocusRequester) {
    val diagnostics = (LocalContext.current.applicationContext as LunaApplication).graph.artwork.diagnostics
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsPageLink(stringResource(R.string.diag_logo_coverage), Modifier.focusRequester(first)) { input ->
            DiagnosticSources(input, liveOnly = true) { source, target -> LogoCoverageScreen(source, target) }
        }
        SettingsPageLink(stringResource(R.string.diag_logo_playlist_events)) { input ->
            LogoEventsScreen(LogoSource.PLAYLIST, input)
        }
        SettingsPageLink(stringResource(R.string.diag_logo_epg_events)) { input ->
            LogoEventsScreen(LogoSource.EPG, input)
        }
        SettingsConfirmLink(stringResource(R.string.tmdb_stats_reset),
            stringResource(R.string.tmdb_stats_reset), onConfirm = { diagnostics.reset() })
    }
    FirstFocus(first)
}

@Composable
private fun LogoCoverageScreen(source: Source, first: FocusRequester) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    SnapshotPage(first, load = { graph.catalogReader.logoCounts(source.id) }) { counts ->
        Metric(R.string.diag_logo_total, counts.total.toString())
        Metric(R.string.diag_logo_with_url, counts.withUrl.toString())
        Metric(R.string.diag_logo_without_url, (counts.total - counts.withUrl).toString())
        Text(stringResource(R.string.diag_logo_coverage_hint), color = C.Secondary, style = T.MenuValue)
    }
}

private fun LogoEvent.label(): Int = when (this) {
    LogoEvent.NO_URL -> R.string.diag_logo_missing
    LogoEvent.LOADED -> R.string.diag_logo_loaded
    LogoEvent.HTTP -> R.string.diag_logo_http
    LogoEvent.NETWORK -> R.string.diag_logo_network
    LogoEvent.REJECTED -> R.string.diag_logo_rejected
    LogoEvent.DECODE -> R.string.diag_logo_decode
    LogoEvent.CACHE_HIT -> R.string.diag_logo_cache_hit
    LogoEvent.DISK_HIT -> R.string.diag_artwork_disk_hits
    LogoEvent.NEGATIVE_HIT -> R.string.diag_logo_negative_hit
}

@Composable
private fun LogoEventsScreen(origin: LogoSource, first: FocusRequester) {
    val loader = (LocalContext.current.applicationContext as LunaApplication).graph.artwork
    SnapshotPage(first, load = { withContext(Dispatchers.IO) { loader.diagnostics.snapshot(origin) to loader.cacheUsage() } }) { (events, cache) ->
        listOf(LogoEvent.LOADED, LogoEvent.NO_URL, LogoEvent.HTTP, LogoEvent.NETWORK, LogoEvent.REJECTED,
            LogoEvent.DECODE, LogoEvent.CACHE_HIT, LogoEvent.DISK_HIT, LogoEvent.NEGATIVE_HIT).forEach {
            Metric(it.label(), (events[it] ?: 0L).toString())
        }
        Metric(R.string.diag_artwork_cache, bytesLabel(cache.bytes.toLong()) + " / " + bytesLabel(cache.maxBytes.toLong()))
        Text(stringResource(R.string.diag_logo_events_hint), color = C.Secondary, style = T.MenuValue)
    }
}

@Composable
private fun PassiveMetric(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = D.PanelPadding)) {
        Text(label, color = C.Secondary, style = T.MenuValue)
        Text(value, color = C.Text, style = T.MenuLabel)
    }
}

@Composable
private fun PassiveMetric(label: Int, value: String) = PassiveMetric(stringResource(label), value)

private data class RemoteSample(val code: Int, val action: Int, val repeats: Int,
                                val duration: Long, val canceled: Boolean)

@Composable
internal fun RemoteDiagnosticsScreen(first: FocusRequester) {
    var sample by remember { mutableStateOf<RemoteSample?>(null) }
    val visible = LocalSettingsPageVisible.current
    Box(Modifier.fillMaxSize().focusRequester(first)
        .onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (!visible || native.keyCode in setOf(NativeKey.KEYCODE_BACK, NativeKey.KEYCODE_HOME,
                NativeKey.KEYCODE_POWER, NativeKey.KEYCODE_VOLUME_UP, NativeKey.KEYCODE_VOLUME_DOWN,
                NativeKey.KEYCODE_VOLUME_MUTE)) return@onPreviewKeyEvent false
            sample = RemoteSample(native.keyCode, native.action, native.repeatCount,
                (native.eventTime - native.downTime).coerceAtLeast(0L), native.isCanceled)
            true
        }.focusable()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            Text(stringResource(R.string.diag_remote_press), color = C.Text, style = T.MenuLabel)
            Text(stringResource(R.string.diag_remote_hint), color = C.Secondary, style = T.MenuValue)
            sample?.let { s ->
                PassiveMetric(R.string.diag_remote_key, NativeKey.keyCodeToString(s.code))
                PassiveMetric("KeyCode", s.code.toString())
                PassiveMetric(R.string.diag_remote_action, when (s.action) {
                    NativeKey.ACTION_DOWN -> "DOWN"
                    NativeKey.ACTION_UP -> if (s.canceled) "UP / CANCELED" else "UP"
                    else -> s.action.toString()
                })
                PassiveMetric(R.string.diag_remote_repeats, s.repeats.toString())
                PassiveMetric(R.string.diag_remote_duration, stringResource(R.string.diag_millis, s.duration))
            }
        }
    }
    FirstFocus(first)
}
