package app.lunatv.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.playback.*
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun ChannelPreview(owner: PlaybackOwner, modifier: Modifier) {
    val state by owner.session.state.collectAsStateWithLifecycle()
    val current = owner.launch ?: return
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        VideoHost(owner.session.engine, state.playback.videoAspectRatio(), current.preferences.picture, Modifier.fillMaxSize(),
            subtitleSize = current.preferences.subtitleTextSize)
        if (state.waiting || state.playback.phase == PlayPhase.BUFFERING || state.playback.phase == PlayPhase.ERROR) {
            val label = when {
                state.playback.phase == PlayPhase.ERROR && !state.waiting -> R.string.play_error
                state.waiting -> R.string.play_connecting
                else -> null
            }
            if (label == null) BufferingSpinner() else Text(stringResource(label), Modifier.background(C.Surface).padding(5.dp), color = C.Text, fontSize = 12.sp)
        }
    }
}
