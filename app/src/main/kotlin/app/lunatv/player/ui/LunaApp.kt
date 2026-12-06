package app.lunatv.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackOwner
import app.lunatv.player.playback.PlaybackMode
import app.lunatv.player.playback.PlaybackSession
import app.lunatv.player.playback.Media3Engine
import app.lunatv.player.LunaApplication
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import app.lunatv.player.ui.player.FullscreenPlayer
import app.lunatv.player.ui.settings.SettingsHub
import app.lunatv.player.ui.settings.SettingsPage
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.navigation.LunaViewModel
import app.lunatv.player.navigation.Navigation
import app.lunatv.player.navigation.Section
import app.lunatv.player.navigation.SourceKind
import app.lunatv.player.ui.sources.*
import app.lunatv.player.ui.catalog.CatalogScreen
import app.lunatv.player.ui.vod.VodScreen
import app.lunatv.player.ui.library.LibraryScreen
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun TvButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 46.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) C.Focus else C.Surface,
            contentColor = if (selected) C.Text else C.Secondary,
            focusedContainerColor = C.Accent,
            focusedContentColor = C.Background,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.02f),
    ) {
        Text(label, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}

private fun Section.label() = when (this) {
    Section.TV -> R.string.nav_tv
    Section.MOVIES -> R.string.nav_movies
    Section.SERIES -> R.string.nav_series
    Section.FAVORITES -> R.string.nav_favorites
    Section.HISTORY -> R.string.nav_history
    Section.SETTINGS -> R.string.nav_settings
}
internal fun SourceKind.label() = when (this) {
    SourceKind.M3U -> R.string.source_m3u
    SourceKind.XTREAM -> R.string.source_xtream
    SourceKind.STALKER -> R.string.source_stalker
    SourceKind.VPORTAL -> R.string.source_vportal
}

@Composable
fun LunaApp(vm: LunaViewModel = viewModel(), sourceVm: SourceViewModel = viewModel()) {
    val nav by vm.navigation.collectAsStateWithLifecycle()
    val sources by sourceVm.sources.collectAsStateWithLifecycle()
    val catalogs by sourceVm.catalogSummaries.collectAsStateWithLifecycle()
    val checkStates by sourceVm.checkStates.collectAsStateWithLifecycle()
    val editing by sourceVm.editing.collectAsStateWithLifecycle()
    val busy by sourceVm.busy.collectAsStateWithLifecycle()
    val error by sourceVm.error.collectAsStateWithLifecycle()
    var settingsPage by remember { mutableStateOf(SettingsPage.ROOT) }
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    val owner = remember(context) { PlaybackOwner(PlaybackSession(Media3Engine(context))) { item, progress ->
        val at = System.currentTimeMillis()
        graph.historyScope.launch {
            try { graph.library.record(item, progress, at) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* history must not interrupt playback */ }
        }
    } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(owner, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) owner.stop()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); owner.release() }
    }
    LaunchedEffect(owner) { owner.session.state.collect { owner.observe(owner.session.state.value) } }
    val currentPlayback = owner.launch
    if (owner.mode == PlaybackMode.FULLSCREEN && currentPlayback != null) {
        FullscreenPlayer(currentPlayback, owner, onExit = owner::stop)
        return
    }
    fun goBack() { if (!busy) {
        if (nav.choosingSource) {
            val wasEditing = editing != null
            sourceVm.clear()
            if (wasEditing) vm.manageSources() else vm.back()
        } else if (settingsPage != SettingsPage.ROOT) settingsPage = SettingsPage.ROOT
        else { sourceVm.clear(); vm.back() }
    } }
    BackHandler(enabled = busy || settingsPage != SettingsPage.ROOT || nav.back() != null) { goBack() }

    Row(
        Modifier.fillMaxSize().background(C.Background).padding(D.ScreenPadding).testTag("luna_shell"),
        horizontalArrangement = Arrangement.spacedBy(D.PanelGap),
    ) {
        val rail = remember { FocusRequester() }
        val content = remember { FocusRequester() }
        LaunchedEffect(nav.choosingSource, nav.source, nav.section, busy) {
            if (busy) return@LaunchedEffect
            // Restore focus to the rail on return; new picker/detail gets its own focus.
            val target = if (nav.choosingSource) content else rail
            repeat(10) {
                // Compose UI 1.7 requestFocus returns Unit, not Boolean.
                if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
        }
        Column(
            Modifier.width(D.RailWidth).fillMaxHeight().background(C.Navigation, RoundedCornerShape(8.dp)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(stringResource(R.string.brand), color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.preview), color = C.Secondary, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Section.entries.forEach { section ->
                TvButton(
                    stringResource(section.label()),
                    { settingsPage = SettingsPage.ROOT; sourceVm.clear(); vm.select(section) },
                    Modifier.fillMaxWidth()
                        .then(if (section == nav.section) Modifier.focusRequester(rail) else Modifier)
                        .testTag("nav_" + section.name.lowercase()),
                    selected = section == nav.section && !nav.choosingSource,
                    enabled = !busy,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(if (sources.isEmpty()) stringResource(R.string.no_source) else stringResource(R.string.saved_count, sources.size), color = C.Secondary, fontSize = 12.sp)
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(if (nav.choosingSource) R.string.choose_source else nav.section.label()),
                color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
            )
            Box(
                Modifier.fillMaxWidth().weight(1f).background(C.Navigation, RoundedCornerShape(8.dp)).padding(D.PanelPadding),
            ) {
                val kind = nav.source
                when {
                    nav.choosingSource && kind != null -> SourceForm(
                        kind, editing, busy, error, content,
                        onSave = { name, connection, live, movies, series ->
                            sourceVm.save(kind, name, connection, live, movies, series) { settingsPage = SettingsPage.PLAYLISTS; vm.manageSources() }
                        }, onBack = ::goBack,
                    )
                    nav.choosingSource -> SourcePicker(nav, content, vm::choose, ::goBack)
                    nav.section == Section.SETTINGS -> SettingsHub(
                        page = settingsPage,
                        onPage = { settingsPage = it },
                        busy = busy,
                        onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) },
                        playlists = {
                            SourceList(sources, busy, error,
                                onAdd = { sourceVm.clear(); vm.addSource() },
                                onEdit = { source -> sourceVm.edit(source) { vm.editSource(source.kind) } },
                                onToggle = sourceVm::toggle,
                                onDelete = sourceVm::delete,
                                checks = checkStates, onCheck = sourceVm::check, onCancelCheck = sourceVm::cancelCheck,
                                catalogs = catalogs, onImport = sourceVm::importCatalog)
                        }
                    )
                    nav.section == Section.TV -> CatalogScreen(
                        owner = owner,
                        onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) },
                        onManage = { sourceVm.clear(); settingsPage = SettingsPage.PLAYLISTS; vm.manageSources() })
                    nav.section == Section.FAVORITES || nav.section == Section.HISTORY -> LibraryScreen(
                        favorite = nav.section == Section.FAVORITES, onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) })
                    else -> androidx.compose.runtime.key(nav.section) {
                        VodScreen(nav.section, onManage = {
                            sourceVm.clear(); settingsPage = SettingsPage.PLAYLISTS; vm.manageSources()
                        })
                    }
                }
            }
            Text(stringResource(R.string.remote_hint), color = C.Secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SourcePicker(nav: Navigation, first: FocusRequester, choose: (SourceKind) -> Unit, back: () -> Unit) {
    val source = nav.source
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (source == null) {
            Text(stringResource(R.string.choose_source_body), color = C.Secondary, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            SourceKind.entries.chunked(2).forEachIndexed { row, kinds ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    kinds.forEachIndexed { col, kind ->
                        TvButton(
                            stringResource(kind.label()), { choose(kind) },
                            Modifier.weight(1f).heightIn(min = 58.dp)
                                .then(if (row == 0 && col == 0) Modifier.focusRequester(first) else Modifier)
                                .testTag("source_" + kind.name.lowercase()),
                        )
                    }
                }
            }
            TvButton(stringResource(R.string.back), back)
        } else {
            Text(stringResource(source.label()), color = C.Accent, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.source_pending), color = C.Secondary, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            TvButton(stringResource(R.string.back), back, Modifier.focusRequester(first))
        }
    }
}
