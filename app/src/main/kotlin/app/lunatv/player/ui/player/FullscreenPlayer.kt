package app.lunatv.player.ui.player

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.playback.*
import app.lunatv.core.PlaybackSpeedPolicy
import app.lunatv.player.LunaApplication
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException

@Composable
internal fun FullscreenPlayer(launch: PlaybackLaunch, onExit: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = remember(launch) { PlaybackSession(Media3Engine(context)) }
    val state by session.state.collectAsStateWithLifecycle()
    val exit by rememberUpdatedState(onExit)
    val graph = (context.applicationContext as LunaApplication).graph
    val settings = graph.settings
    val tracker = remember(launch) { launch.libraryItem?.let { item ->
        HistoryTracker(item) { progress ->
            val at = System.currentTimeMillis()
            graph.historyScope.launch {
                try { graph.library.record(item, progress, at) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* history must never interrupt playback */ }
            }
        }
    } }
    val prefs by settings.playback.collectAsStateWithLifecycle(initialValue = launch.preferences)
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
                refresh?.restore()
                tracker?.close()
                session.stop()
                exit()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            refresh?.restore()
            tracker?.close()
            session.release()
            if (!wasSet) window?.clearFlags(keep)
        }
    }
    LaunchedEffect(session) { session.start(launch) }
    LaunchedEffect(session, tracker) {
        if (tracker != null) session.state.collect { tracker.observe(it.playback, android.os.SystemClock.elapsedRealtime()) }
    }
    LaunchedEffect(refresh, prefs.autoFrameRate, state) { refresh?.update(PlaybackSpeedPolicy.allowAfr(prefs.autoFrameRate, state.playback.speed), state) }
    LaunchedEffect(session, prefs.vodSpeed) { session.setPlaybackSpeed(prefs.vodSpeed) }
    LaunchedEffect(session, prefs.quality) { session.setQuality(prefs.quality) }
    LaunchedEffect(session, prefs.audioLanguage) { session.setAudioLanguage(prefs.audioLanguage) }
    LaunchedEffect(session, prefs.subtitleLanguage) { session.setSubtitleLanguage(prefs.subtitleLanguage) }
    PlayerSurface(session, state, prefs, info = launch.info, onSettings = { update ->
        scope.launch {
            try { settings.updatePlayback(update); saveFailed = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { saveFailed = true }
        }
    }) {
        refresh?.restore()
        tracker?.close()
        session.stop()
        exit()
    }
    if (saveFailed) androidx.compose.runtime.LaunchedEffect(saveFailed) {
        android.widget.Toast.makeText(context, app.lunatv.player.R.string.source_storage_error, android.widget.Toast.LENGTH_SHORT).show()
    }
}
