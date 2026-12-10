package app.lunatv.player.ui.player

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackSession
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay

@Composable
internal fun PlayerStatistics(session: PlaybackSession, afr: Boolean, modifier: Modifier) {
    val snapshot by session.state.collectAsStateWithLifecycle()
    val state = snapshot.playback
    val attempt = snapshot.attempt
    val activity = LocalContext.current as? Activity
    val hz by produceState<Float?>(null, activity) {
        while (true) {
            val display = if (Build.VERSION.SDK_INT >= 30) activity?.display
                else @Suppress("DEPRECATION") activity?.windowManager?.defaultDisplay
            value = display?.refreshRate
            delay(1000)
        }
    }
    Column(modifier.widthIn(max = 420.dp).background(Color.Black.copy(alpha = .84f), RoundedCornerShape(5.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(stringResource(R.string.osd_stats), color = C.Text, fontSize = 16.sp)
        Text(stringResource(R.string.settings_group_video), color = C.Accent, fontSize = 12.sp)
        StatLine(listOfNotNull(state.width.takeIf { it > 0 }?.let { "$it × ${state.height}" },
            state.frameRate?.let { stringResource(R.string.stats_declared_fps, it) }, state.videoCodec).joinToString(" · ").ifBlank { "—" })
        StatLine(state.renderedFramesPerSecond?.let { stringResource(R.string.stats_rendered_fps, it) }
            ?: stringResource(R.string.stats_rendered_fps_unknown))
        state.videoDecoder?.let { StatLine(stringResource(R.string.stats_video_decoder, it)) }
        state.videoBitrate?.let { StatLine(stringResource(R.string.stats_video_bitrate, it / 1_000_000.0)) }
        state.droppedFrames?.let { StatLine(stringResource(R.string.stats_dropped_frames, it)) }
        Text(stringResource(R.string.settings_group_audio), color = C.Accent, fontSize = 12.sp)
        StatLine(state.audioCodec ?: "—")
        state.audioDecoder?.let { StatLine(stringResource(R.string.stats_audio_decoder, it)) }
        if (state.audioSampleRate != null && state.audioChannels != null)
            StatLine(stringResource(R.string.stats_audio_format, state.audioSampleRate, state.audioChannels))
        state.configuredPcmChannels?.let { StatLine(stringResource(R.string.stats_pcm_output, it)) }
        if (state.configuredEncodedAudio) StatLine(stringResource(R.string.stats_encoded_output))
        Text(stringResource(R.string.stats_display), color = C.Accent, fontSize = 12.sp)
        hz?.let { StatLine(stringResource(R.string.stats_refresh_rate, it)) }
        StatLine(stringResource(R.string.auto_frame_rate) + ": " + stringResource(if (afr) R.string.source_enabled else R.string.source_disabled))
        Text(stringResource(R.string.stats_connection), color = C.Accent, fontSize = 12.sp)
        StatLine(stringResource(R.string.osd_buffered, state.bufferedMs / 1000.0))
        state.downloadBitsPerSecond?.let { StatLine(stringResource(R.string.stats_download_rate, it / 1_000_000.0)) }
        state.estimatedBandwidthBitsPerSecond?.let { StatLine(stringResource(R.string.stats_bandwidth_estimate, it / 1_000_000.0)) }
        state.downloadedBytes?.let { StatLine(stringResource(R.string.stats_downloaded, it / 1_048_576.0)) }
        StatLine(stringResource(R.string.stats_retry_attempt, attempt))
    }
}
@Composable private fun StatLine(value: String) { Text(value, color = C.Secondary, fontSize = 11.sp, maxLines = 2) }
