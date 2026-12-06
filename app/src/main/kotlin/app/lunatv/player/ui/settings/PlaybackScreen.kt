package app.lunatv.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun <T> Choice(label: String, values: List<T>, selected: T, title: @Composable (T) -> String, onChange: (T) -> Unit) {
    Text(label, color = C.Secondary, fontSize = 14.sp)
    TvButton(title(selected) + "  ›", { onChange(values[(values.indexOf(selected) + 1) % values.size]) }, Modifier.fillMaxWidth())
}

@Composable
internal fun PlaybackSettingsScreen(onPlayback: (PlaybackLaunch) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = (context.applicationContext as LunaApplication).graph.settings
    val saved by settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    fun change(update: (PlaybackPreferences) -> PlaybackPreferences) {
        scope.launch {
            try { settings.updatePlayback(update); error = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    var test by remember { mutableStateOf(false) }
    BackHandler { if (test) test = false else onBack() }
    val p = saved
    if (p == null) {
        Column { Text(stringResource(R.string.settings_loading), color = C.Secondary); TvButton(stringResource(R.string.back), onBack) }
        return
    }
    if (test) {
        PlaybackTestScreen(p, onPlayback) { test = false }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.playback_settings), color = C.Text, fontSize = 23.sp)
        Choice(stringResource(R.string.buffer_profile), BufferProfile.entries, p.buffer, { value ->
            stringResource(when (value) {
                BufferProfile.FAST -> R.string.buffer_fast
                BufferProfile.BALANCED -> R.string.buffer_balanced
                BufferProfile.STABLE -> R.string.buffer_stable
            })
        }) { value -> change { it.copy(buffer = value) } }
        Choice(stringResource(R.string.picture_mode), PictureMode.entries, p.picture, { value ->
            stringResource(when (value) {
                PictureMode.FIT -> R.string.picture_fit
                PictureMode.FILL -> R.string.picture_fill
                PictureMode.ZOOM -> R.string.picture_zoom
            })
        }) { value -> change { it.copy(picture = value) } }
        Choice(stringResource(R.string.video_quality), VideoQuality.entries, p.quality, { value ->
            if (value == VideoQuality.AUTO) stringResource(R.string.play_auto) else value.maxHeight.toString() + "p"
        }) { value -> change { it.copy(quality = value) } }
        Choice(stringResource(R.string.vod_speed), PlaybackSpeedPolicy.rates, p.vodSpeed, { value ->
            java.text.NumberFormat.getInstance().format(value.toDouble()) + "×"
        }) { value -> change { it.copy(vodSpeed = value) } }
        Text(stringResource(R.string.vod_speed_hint), color = C.Secondary, fontSize = 14.sp)
        Choice(stringResource(R.string.audio_output), AudioOutput.entries, p.audioOutput, { value ->
            stringResource(if (value == AudioOutput.AUTO) R.string.audio_output_auto else R.string.audio_output_pcm)
        }) { value -> change { it.copy(audioOutput = value) } }
        Text(stringResource(R.string.audio_output_hint), color = C.Secondary, fontSize = 14.sp)
        Choice(stringResource(R.string.audio_language), AudioLanguage.entries, p.audioLanguage, { value ->
            stringResource(when (value) {
                AudioLanguage.AUTO -> R.string.play_auto
                AudioLanguage.RUSSIAN -> R.string.lang_ru
                AudioLanguage.GERMAN -> R.string.lang_de
                AudioLanguage.ENGLISH -> R.string.lang_en
            })
        }) { value -> change { it.copy(audioLanguage = value) } }
        Choice(stringResource(R.string.subtitle_language), SubtitleLanguage.entries, p.subtitleLanguage, { value ->
            stringResource(when (value) {
                SubtitleLanguage.OFF -> R.string.play_off
                SubtitleLanguage.AUTO -> R.string.play_auto
                SubtitleLanguage.RUSSIAN -> R.string.lang_ru
                SubtitleLanguage.GERMAN -> R.string.lang_de
                SubtitleLanguage.ENGLISH -> R.string.lang_en
            })
        }) { value -> change { it.copy(subtitleLanguage = value) } }
        Choice(stringResource(R.string.subtitle_text_size), SubtitleTextSize.entries, p.subtitleTextSize, { value ->
            value.percent.toString() + "%"
        }) { value -> change { it.copy(subtitleTextSize = value) } }
        Text(stringResource(R.string.subtitle_text_size_hint), color = C.Secondary, fontSize = 14.sp)
        TvButton(stringResource(R.string.auto_frame_rate) + ": " + stringResource(if (p.autoFrameRate) R.string.source_enabled else R.string.source_disabled),
            { change { it.copy(autoFrameRate = !it.autoFrameRate) } }, Modifier.fillMaxWidth())
        Text(stringResource(R.string.auto_frame_rate_hint), color = C.Secondary, fontSize = 14.sp)
        TvButton(stringResource(R.string.decoder_fallback) + ": " + stringResource(if (p.decoderFallback) R.string.source_enabled else R.string.source_disabled),
            { change { it.copy(decoderFallback = !it.decoderFallback) } }, Modifier.fillMaxWidth())
        Choice(stringResource(R.string.osd_timeout), listOf(2, 3, 5, 7, 10, 15, 20), p.osdSeconds, { value ->
            stringResource(R.string.seconds_value, value)
        }) { value -> change { it.copy(osdSeconds = value) } }
        Choice(stringResource(R.string.osd_opacity), listOf(50, 60, 70, 80, 90, 100), p.osdOpacity, { value ->
            value.toString() + "%"
        }) { value -> change { it.copy(osdOpacity = value) } }
        TvButton(stringResource(R.string.osd_on_start) + ": " + stringResource(if (p.osdOnStart) R.string.source_enabled else R.string.source_disabled),
            { change { it.copy(osdOnStart = !it.osdOnStart) } }, Modifier.fillMaxWidth())
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text)
        TvButton(stringResource(R.string.test_playback), { test = true })
        TvButton(stringResource(R.string.reset_playback), { change { PlaybackPreferences() } })
        TvButton(stringResource(R.string.back), onBack)
    }
}
