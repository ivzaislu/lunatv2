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

@Composable
internal fun FullscreenPlayer(launch: PlaybackLaunch, onExit: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = remember(launch) { PlaybackSession(Media3Engine(context)) }
    val state by session.state.collectAsStateWithLifecycle()
    val exit by rememberUpdatedState(onExit)
    val window = (context as? Activity)?.window
    DisposableEffect(session, lifecycle, window) {
        val keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val wasSet = window?.attributes?.flags?.and(keep) == keep
        window?.addFlags(keep)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                session.stop()
                exit()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.release()
            if (!wasSet) window?.clearFlags(keep)
        }
    }
    LaunchedEffect(session) { session.start(launch) }
    PlayerSurface(session, state, launch.preferences) {
        session.stop()
        exit()
    }
}
