package app.lunatv.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import app.lunatv.player.ui.components.rememberDrawerMotion
import app.lunatv.player.ui.components.drawerContentShift
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.key.*
import android.view.KeyEvent as NativeKey
import androidx.compose.ui.text.style.TextOverflow
import app.lunatv.player.ui.components.MainMenu
import app.lunatv.player.ui.components.LeftDrawerState
import app.lunatv.player.ui.components.LocalLeftDrawer
import app.lunatv.player.ui.components.SidePanel
import app.lunatv.player.ui.components.browseRemote
import app.lunatv.player.ui.components.LocalOpenMainMenu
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
import app.lunatv.player.playback.prepareStartupLive
import app.lunatv.player.playback.observeLiveVisibility
import app.lunatv.core.PlaylistRef
import kotlinx.coroutines.withTimeoutOrNull
import app.lunatv.player.LunaApplication
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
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
import app.lunatv.player.ui.vod.VodBrowseMemory
import app.lunatv.player.ui.vod.LocalVodBrowseMemory
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.settings.SettingsBack
import app.lunatv.player.ui.settings.LocalSettingsBack
import app.lunatv.player.ui.settings.SettingsPages
import app.lunatv.player.ui.settings.SettingsPageHost
import app.lunatv.player.ui.components.FocusReturn
import app.lunatv.player.ui.components.LocalFocusReturn
import app.lunatv.player.ui.components.returnFocus
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import app.lunatv.player.ui.library.LibraryScreen
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.lunaButtonColors
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun TvButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true) {
    app.lunatv.player.ui.components.TvActionSurface(
        onClick = onClick, enabled = enabled, selected = selected,
        modifier = modifier.returnFocus()
    ) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = if (selected) T.MenuSelected else T.MenuLabel)
    }
}

private fun Section.label() = when (this) {
    Section.TV -> R.string.nav_tv
    Section.MOVIES -> R.string.nav_movies
    Section.SERIES -> R.string.nav_series
    Section.VPORTAL -> R.string.source_vportal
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

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun LunaApp(vm: LunaViewModel = viewModel(), sourceVm: SourceViewModel = viewModel(),
            onExitApplication: () -> Unit = {}) {
    val nav by vm.navigation.collectAsStateWithLifecycle()
    val busy by sourceVm.busy.collectAsStateWithLifecycle()
    var settingsPage by remember { mutableStateOf(SettingsPage.ROOT) }
    val drawer = remember { LeftDrawerState() }
    val vodMemory = remember { VodBrowseMemory() }
    val focusReturn = remember { FocusReturn() }
    val savedSections = rememberSaveableStateHolder()
    val menuOpen = drawer.level != null
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val innerSettingsBack = remember { SettingsBack() }
    val settingsPages = remember { SettingsPages() }
    var sourcePicker by remember { mutableStateOf<Navigation?>(null) }
    var selectedPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistChild by remember { mutableStateOf<PlaylistSettingsChild?>(null) }
    var sourceEditSection by remember { mutableStateOf(SourceEditSection.ALL) }
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    val portalSources by graph.sources.vportalSources.collectAsStateWithLifecycle(initialValue = null)
    val hasVPortal = portalSources?.isNotEmpty() == true
    val owner = remember(context) { PlaybackOwner(PlaybackSession(Media3Engine(context)),
        recordArchive = { item, progress ->
            val at = System.currentTimeMillis()
            graph.historyScope.launch {
                try { graph.library.recordArchive(item, progress, at) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* history must not interrupt playback */ }
            }
        }) { item, progress ->
        val at = System.currentTimeMillis()
        graph.historyScope.launch {
            try { graph.library.record(item, progress, at) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* history must not interrupt playback */ }
        }
    } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Once per activity creation, not every return from fullscreen or foreground resume.
    var startupPending by rememberSaveable { mutableStateOf(true) }
    var startupRef by remember { mutableStateOf<PlaylistRef?>(null) }
    LaunchedEffect(owner, lifecycle, startupPending) {
        if (!startupPending) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!startupPending) return@repeatOnLifecycle
            try {
                if (nav.section == Section.TV && !settingsOpen && owner.launch == null) {
                    val launch = withTimeoutOrNull(4_000L) { graph.prepareStartupLive { startupRef = it } }
                    if (startupPending && launch != null && owner.launch == null)
                        owner.open(launch, PlaybackMode.FULLSCREEN)
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { /* Missing/obsolete local channel: open ordinary TV browser. */ }
            finally { startupPending = false }
        }
    }
    // Start the existing delayed EPG workers only after startup has resolved
    // the local resume/ordinary-browser decision. No import is a startup dependency.
    LaunchedEffect(graph, lifecycle, startupPending) {
        if (startupPending) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { graph.epg.warmBindingsWhileStarted(startupRef?.sourceId) }
            graph.epg.refreshWhileStarted()
        }
    }
    DisposableEffect(owner, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> owner.suspendForBackground()
                Lifecycle.Event.ON_START -> owner.resumeFromBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); owner.release() }
    }
    LaunchedEffect(owner) { owner.session.state.collect { owner.observe(owner.session.state.value) } }
    LaunchedEffect(graph, owner, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            graph.observeLiveVisibility(owner)
        }
    }
    val currentPlayback = owner.launch
    val fullscreen = owner.mode == PlaybackMode.FULLSCREEN && currentPlayback != null
    val prefs by graph.settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val appearance by graph.settings.appearance.collectAsStateWithLifecycle(initialValue = null)
    fun openSettings(page: SettingsPage = SettingsPage.ROOT) {
        if (busy) return
        drawer.close()
        sourcePicker = null
        settingsPage = page
        settingsOpen = true
    }
    fun closeSettings() {
        if (busy) return
        settingsPages.clear()
        innerSettingsBack.clear()
        sourceVm.clear()
        sourcePicker = null
        selectedPlaylist = null
        playlistChild = null
        sourceEditSection = SourceEditSection.ALL
        settingsPage = SettingsPage.ROOT
        settingsOpen = false
    }
    fun settingsBack() {
        if (busy) return
        if (innerSettingsBack.dispatchInput()) return
        if (settingsPages.pop()) return
        if (innerSettingsBack.dispatch()) return
        val picker = sourcePicker
        if (picker != null) {
            val wasEditing = sourceVm.editing.value != null
            sourceVm.clear()
            sourcePicker = if (wasEditing || picker.source == null) null else picker.copy(source = null)
        } else if (settingsPage != SettingsPage.ROOT) settingsPage = SettingsPage.ROOT
        else closeSettings()
    }
    // One stable Activity-level navigation callback for both root and open
    // menu. Catalogue handlers explicitly opt out while the drawer is open,
    // so subcomposition/re-registration cannot steal the exit Back.
    var exiting by remember { mutableStateOf(false) }
    fun browseBack() {
        if (exiting) return
        if (nav.choosingSource && drawer.level == null) vm.back()
        else drawer.back {
            exiting = true
            try {
                owner.stop()
            } finally {
                onExitApplication()
            }
        }
    }
    BackHandler(enabled = !startupPending && !settingsOpen && !fullscreen && !busy) {
        browseBack()
    }

    BackHandler(enabled = startupPending) { startupPending = false }

    val content = remember { FocusRequester() }
    val shell = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var shellHasFocus by remember { mutableStateOf(false) }
    var shellIsFocused by remember { mutableStateOf(false) }
    val openMenu: (() -> Unit)? = if (startupPending || busy || settingsOpen || fullscreen) null else ({ drawer.main() })
    val window = LocalWindowInfo.current
    val modalOpen = menuOpen || settingsOpen
    // Keep an invisible focus target only as a fallback for loading/empty
    // content. The actual guide, poster grid and library own normal focus.
    LaunchedEffect(nav.section, fullscreen, modalOpen, busy, shellHasFocus, startupPending) {
        if (startupPending || fullscreen || modalOpen || busy || shellHasFocus) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        repeat(2) { withFrameNanos { } }
        if (!shellHasFocus) runCatching {
            shell.requestFocus()
            focusManager.moveFocus(FocusDirection.Enter)
        }
    }
    LaunchedEffect(modalOpen, nav.section, fullscreen) {
        val section = nav.section.name + if (fullscreen) ":player" else ":browse"
        if (modalOpen) focusReturn.capture(section)
        else {
            val target = focusReturn.consume(section) ?: return@LaunchedEffect
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            runCatching { target.requestFocus() }
        }
    }
    // A confirmed empty source list may remove the current section. Do not
    // interrupt a running fullscreen playback when a source is disabled.
    LaunchedEffect(portalSources, nav.section, fullscreen) {
        if (portalSources?.isEmpty() == true && nav.section == Section.VPORTAL && !fullscreen)
            vm.select(Section.TV)
    }
    val remote = browseRemote(prefs, !startupPending && !busy && !settingsOpen && !menuOpen && !fullscreen, { openMenu?.invoke() }, { openSettings() })
    if (startupPending) {
        Box(Modifier.fillMaxSize().background(C.Background), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.ui_loading), color = C.Secondary, fontSize = 16.sp)
        }
    } else if (fullscreen && currentPlayback != null) {
        FullscreenPlayer(currentPlayback, owner, onOpenSettings = { openSettings() }, onNavigate = { section ->
            if (section == Section.SETTINGS) openSettings()
            else if (section != Section.VPORTAL || hasVPortal) { owner.stop(); vm.select(section) }
        }, onExit = {
            // Only a live player opened from the TV catalog can return to its preview.
            if (startupRef != null || nav.section != Section.TV || appearance?.previewEnabled != true || !owner.returnToPreview())
                owner.stop()
        })
    } else CompositionLocalProvider(LocalOpenMainMenu provides openMenu, LocalLeftDrawer provides drawer, LocalVodBrowseMemory provides vodMemory, LocalFocusReturn provides focusReturn) {
        // A single outside shape and base surface for the rail, playlist
        // tree and browse content. Adjacent zones share edges at every width.
        BoxWithConstraints(Modifier.fillMaxSize().background(C.Background).padding(D.ScreenPadding)
            .clip(D.BrowseShape).background(C.Navigation).testTag("luna_shell")
            .then(remote)
            .focusRequester(shell)
            .onFocusChanged { state -> shellHasFocus = state.hasFocus; shellIsFocused = state.isFocused }
            .onPreviewKeyEvent { event ->
                // Some TV remotes deliver a physical BACK to the Compose focus
                // tree. Consume both phases only while navigation owns Back;
                // system Back still uses the Activity callback above.
                if (drawer.level != null && !settingsOpen && !busy &&
                    event.nativeKeyEvent.keyCode == NativeKey.KEYCODE_BACK) {
                    if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) browseBack()
                    return@onPreviewKeyEvent true
                }
                if (!shellIsFocused || openMenu == null) return@onPreviewKeyEvent false
                val direction = event.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)
                if (!direction) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                    if (event.key == Key.DirectionLeft) drawer.groups()
                    else focusManager.moveFocus(FocusDirection.Enter)
                }
                true
            }.focusable()) {
            val navigationEnabled = !settingsOpen && !busy && !nav.choosingSource
            val motion = rememberDrawerMotion(drawer.level.takeIf { navigationEnabled },
                drawer.provider?.invoke() != null, maxWidth)
            val reserved = if (drawer.compactVisible) D.CompactNavigationWidth else 0.dp
            // Place the original measured catalogue further right using the
            // same animated widths as the rail/tree. Clip at screen edge.
            Box(Modifier.fillMaxSize()
                .offset { IntOffset(if (drawer.compactVisible || menuOpen)
                    drawerContentShift(motion.widths, reserved).roundToPx() else 0, 0) }
                .padding(start = reserved)
                .background(C.Navigation).padding(D.PanelPadding)) {
                when {
                    nav.section == Section.TV -> CatalogScreen(
                        owner = owner,
                        onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) },
                        onManage = { openSettings(SettingsPage.PLAYLISTS) },
                        initialLive = startupRef, onInitialLiveConsumed = { startupRef = null })
                    nav.section == Section.FAVORITES || nav.section == Section.HISTORY ->
                        savedSections.SaveableStateProvider(nav.section.name) {
                            LibraryScreen(favorite = nav.section == Section.FAVORITES,
                                onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) })
                        }
                    else -> savedSections.SaveableStateProvider(nav.section.name) {
                        VodScreen(nav.section, onManage = {
                            openSettings(SettingsPage.PLAYLISTS)
                        }, onPlayback = { owner.open(it, PlaybackMode.FULLSCREEN) })
                    }
                }
            }
            // Transparent pointer shield only; no extra focusable element
            // or window. A tap outside returns to the underlying catalogue.
            if (menuOpen) Box(Modifier.matchParentSize().zIndex(1f)
                .pointerInput(drawer) { detectTapGestures { drawer.close() } })
            if (drawer.compactVisible || menuOpen) Box(Modifier.align(Alignment.CenterStart).zIndex(2f)) {
                MainMenu(drawer, nav.section, motion, hasVPortal = hasVPortal,
                    enabled = navigationEnabled,
                    label = { stringResource(it.label()) },
                    onSelect = { section ->
                        if (section == Section.SETTINGS) openSettings()
                        else if (section != nav.section && (section != Section.VPORTAL || hasVPortal)) {
                            owner.closePreview()
                            settingsPage = SettingsPage.ROOT
                            sourceVm.clear()
                            vm.select(section)
                        }
                    })
            }
        }
    }
    if (!startupPending && settingsOpen) SidePanel(right = true, width = D.DetailPanelWidth, onClosed = ::closeSettings,
        onBack = if (settingsPage != SettingsPage.ROOT || sourcePicker != null || settingsPages.stack.isNotEmpty())
            ::settingsBack else null, dismissEnabled = !busy) { close ->
        val sources by sourceVm.sources.collectAsStateWithLifecycle()
        val catalogs by sourceVm.catalogSummaries.collectAsStateWithLifecycle()
        val importProgress by sourceVm.importProgress.collectAsStateWithLifecycle()
        val checkStates by sourceVm.checkStates.collectAsStateWithLifecycle()
        val editing by sourceVm.editing.collectAsStateWithLifecycle()
        val error by sourceVm.error.collectAsStateWithLifecycle()
        val updatingAll by sourceVm.updatingAll.collectAsStateWithLifecycle()
        CompositionLocalProvider(LocalSettingsBack provides innerSettingsBack) {
        SettingsPageHost(settingsPages) {
        Column(Modifier.fillMaxSize().testTag("settings_drawer"), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
            val title = when {
                sourcePicker?.source != null && editing != null -> stringResource(when (sourceEditSection) {
                    SourceEditSection.NAME -> R.string.source_name
                    SourceEditSection.CONNECTION -> R.string.source_address
                    SourceEditSection.GUIDE -> R.string.epg_shift
                    SourceEditSection.AGENT -> R.string.playlist_user_agent
                    SourceEditSection.CONTENT -> R.string.content_selection
                    SourceEditSection.AUTH -> R.string.playlist_device_auth
                    SourceEditSection.FORMAT -> R.string.playlist_stream_format
                    SourceEditSection.ALL -> sourcePicker?.source?.label() ?: R.string.playlists
                })
                sourcePicker != null -> stringResource(sourcePicker?.source?.label() ?: R.string.choose_source)
                settingsPage == SettingsPage.PLAYLISTS && playlistChild == PlaylistSettingsChild.GUIDE ->
                    stringResource(R.string.playlist_epg_sources)
                settingsPage == SettingsPage.PLAYLISTS && playlistChild == PlaylistSettingsChild.GROUPS ->
                    stringResource(R.string.playlist_manage_groups)
                settingsPage == SettingsPage.PLAYLISTS && playlistChild == PlaylistSettingsChild.ADVANCED ->
                    stringResource(R.string.advanced_options)
                settingsPage == SettingsPage.PLAYLISTS && playlistChild == PlaylistSettingsChild.TMDB ->
                    stringResource(R.string.tmdb_source_policy)
                settingsPage == SettingsPage.PLAYLISTS && selectedPlaylist != null ->
                    sources.firstOrNull { it.id == selectedPlaylist }?.name ?: stringResource(R.string.playlists)
                else -> stringResource(settingsPage.label)
            }
            Text(title,
                modifier = Modifier.fillMaxWidth(),
                color = C.Text, style = T.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val picker = sourcePicker
                val kind = picker?.source
                when {
                    picker != null && kind != null -> {
                        LaunchedEffect(kind) { withFrameNanos {}; runCatching { content.requestFocus() } }
                        val contentSource = editing?.source?.let { stored ->
                            sources.firstOrNull { it.id == stored.id }
                        }
                        if (sourceEditSection == SourceEditSection.CONTENT && editing != null) {
                            if (contentSource != null)
                                SourceContentSettings(contentSource, busy, error, content) { media, enabled ->
                                    sourceVm.setContentEnabled(contentSource.id, media, enabled)
                                }
                        } else SourceForm(kind, editing, busy, error, content,
                            onSave = { name, connection, live, movies, series ->
                                if (editing != null && sourceEditSection == SourceEditSection.NAME)
                                    sourceVm.rename(editing!!.source.id, name) { sourcePicker = null }
                                else sourceVm.save(kind, name, connection, live, movies, series) { sourcePicker = null }
                            }, section = sourceEditSection)
                    }
                    picker != null -> {
                        LaunchedEffect(picker) { withFrameNanos {}; runCatching { content.requestFocus() } }
                        SourcePicker(picker, content, { sourcePicker = picker.choose(it) }, ::settingsBack)
                    }
                    else -> SettingsHub(settingsPage, { settingsPage = it }, busy,
                        onPlayback = { value -> closeSettings(); owner.open(value, PlaybackMode.FULLSCREEN) },
                        catalogs = catalogs, progress = importProgress,
                        playlists = {
                            SourceList(sources, busy, error, selected = selectedPlaylist, onSelect = {
                                selectedPlaylist = it; playlistChild = null; sourceEditSection = SourceEditSection.ALL
                            }, child = playlistChild, onChild = { playlistChild = it },
                                returnSection = sourceEditSection,
                                onAdd = { sourceVm.clear(); sourceEditSection = SourceEditSection.ALL; sourcePicker = Navigation(Section.SETTINGS).addSource() },
                                onEdit = { source, section ->
                                    sourceEditSection = section
                                    sourceVm.edit(source) { sourcePicker = Navigation(Section.SETTINGS).addSource().choose(source.kind) }
                                },
                                onToggle = sourceVm::toggle, onDelete = sourceVm::delete,
                                checks = checkStates, onCheck = sourceVm::check, onCancelCheck = sourceVm::cancelCheck,
                                catalogs = catalogs, onImport = sourceVm::importCatalog, progress = importProgress,
                                updatingAll = updatingAll, onUpdateAll = sourceVm::updateAll)
                        })
                }
            }
        }
        }
        }
    }
}

@Composable
private fun SourcePicker(nav: Navigation, first: FocusRequester, choose: (SourceKind) -> Unit, back: () -> Unit) {
    val source = nav.source
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        if (source == null) {
            Text(stringResource(R.string.choose_source_body), color = C.Secondary, style = T.MenuValue)
            SourceKind.entries.forEachIndexed { index, kind ->
                app.lunatv.player.ui.settings.SettingRow(stringResource(kind.label()), { choose(kind) },
                    Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .testTag("source_" + kind.name.lowercase()))
            }
        } else {
            Text(stringResource(source.label()), color = C.Accent, style = T.PanelTitle)
            Text(stringResource(R.string.source_pending), color = C.Secondary, style = T.MenuValue)
            Spacer(Modifier.weight(1f))
        }
    }
}
