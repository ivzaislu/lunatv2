package app.lunatv.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
    SettingsLocalBack(test) { test = false }
    val p = saved
    if (p == null) {
        Column { Text(stringResource(R.string.settings_loading), color = C.Secondary) }
        return
    }
    if (test) {
        PlaybackTestScreen(p, onPlayback) { test = false }
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsHeading(stringResource(R.string.settings_group_video))
        SettingChoice(stringResource(R.string.buffer_profile), BufferProfile.entries, p.buffer, { value ->
            stringResource(when (value) {
                BufferProfile.FAST -> R.string.buffer_fast
                BufferProfile.BALANCED -> R.string.buffer_balanced
                BufferProfile.STABLE -> R.string.buffer_stable
            })
        }, Modifier.focusRequester(first)) { value -> change { it.copy(buffer = value) } }
        SettingChoice(stringResource(R.string.picture_mode), PictureMode.entries, p.picture, { value ->
            stringResource(when (value) {
                PictureMode.FIT -> R.string.picture_fit
                PictureMode.FILL -> R.string.picture_fill
                PictureMode.ZOOM -> R.string.picture_zoom
            })
        }) { value -> change { it.copy(picture = value) } }
        SettingChoice(stringResource(R.string.video_quality), VideoQuality.entries, p.quality, { value ->
            if (value == VideoQuality.AUTO) stringResource(R.string.play_auto) else value.maxHeight.toString() + "p"
        }) { value -> change { it.copy(quality = value) } }
        SettingChoice(stringResource(R.string.vod_speed), PlaybackSpeedPolicy.rates, p.vodSpeed, { value ->
            java.text.NumberFormat.getInstance().format(value.toDouble()) + "×"
        }) { value -> change { it.copy(vodSpeed = value) } }
        Text(stringResource(R.string.vod_speed_hint), color = C.Secondary, fontSize = 14.sp)
        SettingsHeading(stringResource(R.string.settings_group_audio))
        SettingChoice(stringResource(R.string.audio_output), AudioOutput.entries, p.audioOutput, { value ->
            stringResource(if (value == AudioOutput.AUTO) R.string.audio_output_auto else R.string.audio_output_pcm)
        }) { value -> change { it.copy(audioOutput = value) } }
        Text(stringResource(R.string.audio_output_hint), color = C.Secondary, fontSize = 14.sp)
        SettingChoice(stringResource(R.string.audio_language), AudioLanguage.entries, p.audioLanguage, { value ->
            stringResource(when (value) {
                AudioLanguage.AUTO -> R.string.play_auto
                AudioLanguage.RUSSIAN -> R.string.lang_ru
                AudioLanguage.GERMAN -> R.string.lang_de
                AudioLanguage.ENGLISH -> R.string.lang_en
            })
        }) { value -> change { it.copy(audioLanguage = value) } }
        SettingChoice(stringResource(R.string.subtitle_language), SubtitleLanguage.entries, p.subtitleLanguage, { value ->
            stringResource(when (value) {
                SubtitleLanguage.OFF -> R.string.play_off
                SubtitleLanguage.AUTO -> R.string.play_auto
                SubtitleLanguage.RUSSIAN -> R.string.lang_ru
                SubtitleLanguage.GERMAN -> R.string.lang_de
                SubtitleLanguage.ENGLISH -> R.string.lang_en
            })
        }) { value -> change { it.copy(subtitleLanguage = value) } }
        SettingChoice(stringResource(R.string.subtitle_text_size), SubtitleTextSize.entries, p.subtitleTextSize, { value ->
            value.percent.toString() + "%"
        }) { value -> change { it.copy(subtitleTextSize = value) } }
        Text(stringResource(R.string.subtitle_text_size_hint), color = C.Secondary, fontSize = 14.sp)
        SettingsHeading(stringResource(R.string.settings_group_advanced))
        SettingRow(stringResource(R.string.auto_frame_rate), { change { it.copy(autoFrameRate = !it.autoFrameRate) } },
            value = stringResource(if (p.autoFrameRate) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.autoFrameRate) "●" else "○")
        Text(stringResource(R.string.auto_frame_rate_hint), color = C.Secondary, fontSize = 14.sp)
        SettingRow(stringResource(R.string.decoder_fallback), { change { it.copy(decoderFallback = !it.decoderFallback) } },
            value = stringResource(if (p.decoderFallback) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.decoderFallback) "●" else "○")
        SettingsHeading(stringResource(R.string.settings_group_osd))
        SettingChoice(stringResource(R.string.osd_timeout), listOf(2, 3, 5, 7, 10, 15, 20), p.osdSeconds, { value ->
            stringResource(R.string.seconds_value, value)
        }) { value -> change { it.copy(osdSeconds = value) } }
        SettingChoice(stringResource(R.string.osd_opacity), listOf(50, 60, 70, 80, 90, 100), p.osdOpacity, { value ->
            value.toString() + "%"
        }) { value -> change { it.copy(osdOpacity = value) } }
        SettingRow(stringResource(R.string.osd_on_start), { change { it.copy(osdOnStart = !it.osdOnStart) } },
            value = stringResource(if (p.osdOnStart) R.string.source_enabled else R.string.source_disabled),
            symbol = if (p.osdOnStart) "●" else "○")
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text)
        SettingRow(stringResource(R.string.test_playback), { test = true })
        var confirm by remember { mutableStateOf(false) }
        SettingsLocalBack(confirm) { confirm = false }
        SettingRow(stringResource(R.string.reset_playback), { confirm = !confirm })
        if (confirm) {
            SettingRow(stringResource(R.string.settings_confirm_reset), { change { it.resetPlaybackOnly() }; confirm = false })
            SettingRow(stringResource(R.string.cancel), { confirm = false })
        }
    }
}
