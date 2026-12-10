package app.lunatv.player.ui.player

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.playback.*
import app.lunatv.core.PlaybackSpeedPolicy
import app.lunatv.player.LunaApplication
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import app.lunatv.core.GuideWindow
import app.lunatv.core.GuideTimeline
import app.lunatv.player.ui.guide.halfHourStart
import app.lunatv.player.ui.components.loadLiveLogo
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import app.lunatv.player.navigation.Section
import app.lunatv.player.R
import app.lunatv.core.LibraryKey
import app.lunatv.core.GuideProgramme
import app.lunatv.core.GuideSchedule
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.catch

@Composable
internal fun FullscreenPlayer(launch: PlaybackLaunch, owner: PlaybackOwner, onOpenSettings: (() -> Unit)? = null, onNavigate: ((Section) -> Unit)? = null, onExit: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = owner.session
    val exit by rememberUpdatedState(onExit)
    val graph = (context.applicationContext as LunaApplication).graph
    val settings = graph.settings
    val prefs by settings.playback.collectAsStateWithLifecycle(initialValue = launch.preferences)
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = app.lunatv.core.AppearancePreferences())
    val latestPrefs by rememberUpdatedState(prefs)
    LaunchedEffect(launch) {
        session.state.first { it.stage == ConnectionStage.FINISHED && it.playback.phase == PlayPhase.ENDED }
        if (owner.launch !== launch || owner.mode != PlaybackMode.FULLSCREEN) return@LaunchedEffect
        val advanced = try { owner.advanceSeries(launch, latestPrefs) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (owner.launch === launch)
                android.widget.Toast.makeText(context, R.string.ui_load_failed, android.widget.Toast.LENGTH_SHORT).show()
            false
        }
        // The queue may have advanced, or the user may have left while it was loading.
        // Never exit a replacement launch or a restarted playback session.
        if (!advanced && owner.launch === launch && owner.mode == PlaybackMode.FULLSCREEN &&
            session.state.value.stage == ConnectionStage.FINISHED &&
            session.state.value.playback.phase == PlayPhase.ENDED) {
            if (launch.archiveProgramme == null || !owner.returnToLive(latestPrefs)) exit()
        }
    }
    val scope = rememberCoroutineScope()
    var saveFailed by remember { mutableStateOf(false) }
    val activity = context as? Activity
    val window = activity?.window
    val refresh = remember(activity, session) { activity?.let { DisplayRefresh(it) } }
    DisposableEffect(session, lifecycle, window) {
        val keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val wasSet = window?.attributes?.flags?.and(keep) == keep
        window?.addFlags(keep)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // The root lifecycle owner suspends/resumes the session once.
                // This observer owns only the display-mode lease.
                refresh?.restore()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            refresh?.restore()
            if (!wasSet) window?.clearFlags(keep)
        }
    }
    // AFR needs elapsed-time stability sampling even when the picture is
    // unchanged. Keep it independent of Compose position/statistics updates.
    LaunchedEffect(refresh, prefs.autoFrameRate, session, lifecycle) {
        val display = refresh ?: return@LaunchedEffect
        if (!prefs.autoFrameRate) { display.restore(); return@LaunchedEffect }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val state = session.state.value
                display.update(PlaybackSpeedPolicy.allowAfr(true, state.playback.speed), state)
                delay(300L)
            }
        }
    }
    LaunchedEffect(session, prefs.vodSpeed) { session.setPlaybackSpeed(prefs.vodSpeed) }
    LaunchedEffect(session, prefs.quality) { session.setQuality(prefs.quality) }
    LaunchedEffect(session, prefs.audioLanguage) { session.setAudioLanguage(prefs.audioLanguage) }
    LaunchedEffect(session, prefs.subtitleLanguage) { session.setSubtitleLanguage(prefs.subtitleLanguage) }
    val live = launch.liveTarget
    // Do not block the first picture. Prepare only the first visible channel
    // neighbourhood using the existing shared EPG/artwork caches. No HTTP.
    LaunchedEffect(live, launch.request.kind) {
        val target = live ?: return@LaunchedEffect
        if (launch.request.kind != app.lunatv.core.PlaybackKind.LIVE) return@LaunchedEffect
        session.state.first { it.playback.phase == PlayPhase.PLAYING }
        delay(750)
        if (owner.launch !== launch || owner.mode != PlaybackMode.FULLSCREEN) return@LaunchedEffect
        try {
            val rows = target.queue.rows
            val start = target.index.coerceIn(0, rows.lastIndex)
            val nearby = rows.subList(start, minOf(rows.size, start + 12))
            val from = halfHourStart(System.currentTimeMillis())
            graph.guideRepository(emptyList()).cachedSchedulesForRefs(nearby.map { it.ref },
                GuideWindow(from, from + GuideTimeline.WINDOW_MS))
            val policy = settings.appearance.first()
            if (policy.showChannelLogos) {
                val overrides = settings.playlistLogos.first()
                for (row in nearby) {
                    if (owner.launch !== launch) break
                    loadLiveLogo(graph, row.ref, overrides[row.ref.sourceId] ?: policy.channelLogoSource, cacheOnly = true)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Optional local warm-up; player never waits for it. */ }
    }
    val currentProgramme = launch.archiveProgramme
    val neighbourRepository = remember(graph, live, currentProgramme) {
        if (currentProgramme != null) live?.let { target ->
            target.queue.rows.getOrNull(target.index)?.let { graph.guideRepository(listOf(it)) }
        } else null
    }
    val neighbours = rememberArchiveNeighbours(graph.catalogReader, neighbourRepository, live?.ref, currentProgramme)
    var archiveSwitchBusy by remember(launch) { mutableStateOf(false) }
    fun switchArchive(candidate: GuideProgramme) {
        val target = live ?: return
        if (currentProgramme == null || archiveSwitchBusy || owner.launch !== launch) return
        if (candidate != neighbours.previous && candidate != neighbours.next) return
        archiveSwitchBusy = true
        scope.launch {
            try {
                val ids = graph.catalogReader.archiveProgrammeIds(listOf(target.ref),
                    listOf(GuideSchedule(candidate.channel, listOf(candidate))), System.currentTimeMillis())
                if (owner.launch !== launch || owner.mode != PlaybackMode.FULLSCREEN) return@launch
                if (candidate.id !in ids[candidate.channel].orEmpty() ||
                    !owner.selectArchive(target.queue, target.index, candidate, prefs,
                        segmentResolver = { ref, entry, offset -> graph.catalogReader.resolveArchiveSegment(ref, entry, offset) }) { ref, entry ->
                        graph.catalogReader.resolveArchive(ref, entry)
                    }) {
                    android.widget.Toast.makeText(context, R.string.guide_archive_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (owner.launch === launch)
                    android.widget.Toast.makeText(context, R.string.guide_archive_unavailable, android.widget.Toast.LENGTH_SHORT).show()
            } finally { archiveSwitchBusy = false }
        }
    }
    val item = launch.libraryItem?.takeIf { launch.request.kind == app.lunatv.core.PlaybackKind.LIVE }
    // Reset the displayed value when zapping; VOD/archive need no subscription.
    val isFavorite = if (item == null) false else key(item.key) {
        val favorite = remember(graph, item.key) { graph.library.favorite(item.key).catch { emit(false) } }
        favorite.collectAsStateWithLifecycle(initialValue = false).value
    }
    var favoriteBusy by remember { mutableStateOf(false) }
    PlayerSurface(session, prefs, info = launch.info, onOpenSettings = onOpenSettings,
        liveTarget = live, onSelectLive = { queue, index -> owner.selectLive(queue, index, prefs) }, onNavigate = onNavigate,
        onLastLive = if (owner.previousLive != null) ({ owner.lastLive(prefs) }) else null,
        isFavorite = isFavorite,
        appearance = appearance,
        archiveProgramme = currentProgramme,
        archiveNeighbours = neighbours,
        onArchiveNeighbour = if (currentProgramme != null) ::switchArchive else null,
        onArchive = if (live != null) ({ queue, index, programme ->
            owner.selectArchive(queue, index, programme, prefs,
                segmentResolver = { ref, entry, offset -> graph.catalogReader.resolveArchiveSegment(ref, entry, offset) }) { ref, entry ->
                graph.catalogReader.resolveArchive(ref, entry)
            }
        }) else null,
        onReturnLive = if (launch.request.kind == app.lunatv.core.PlaybackKind.ARCHIVE)
            ({ owner.returnToLive(prefs) }) else null,
        onFavorite = item?.let { current -> {
            if (!favoriteBusy) {
                favoriteBusy = true
                scope.launch {
                    try { graph.library.toggle(current); saveFailed = false }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { saveFailed = true }
                    finally { favoriteBusy = false }
                }
            }
        } },
        onZap = if (launch.liveTarget != null) { direction -> owner.zap(direction, prefs) } else null, onSettings = { update ->
        scope.launch {
            try { settings.updatePlayback(update); saveFailed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { saveFailed = true }
        }
    }) {
        refresh?.restore()
        exit()
    }
    if (saveFailed) androidx.compose.runtime.LaunchedEffect(saveFailed) {
        android.widget.Toast.makeText(context, app.lunatv.player.R.string.source_storage_error, android.widget.Toast.LENGTH_SHORT).show()
    }
}
