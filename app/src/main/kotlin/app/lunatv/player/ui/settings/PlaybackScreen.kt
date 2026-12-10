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
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PlaybackSettingsScreen() {
    val context = LocalContext.current
    val settings = (context.applicationContext as LunaApplication).graph.settings
    val saved by settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val resumeLive by settings.resumeLastLive.collectAsStateWithLifecycle(initialValue = true)
    val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    fun change(update: (PlaybackPreferences) -> PlaybackPreferences) {
        scope.launch {
            try { settings.updatePlayback(update); error = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    fun changeAppearance(update: (AppearancePreferences) -> AppearancePreferences) {
        scope.launch {
            try { settings.updateAppearance(update); error = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    val p = saved
    val a = appearance
    if (p == null || a == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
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
        SettingChoice(stringResource(R.string.video_decoder), VideoDecoder.entries, p.videoDecoder, { value ->
            stringResource(when (value) {
                VideoDecoder.AUTO -> R.string.play_auto
                VideoDecoder.HARDWARE -> R.string.decoder_hardware
                VideoDecoder.SOFTWARE -> R.string.decoder_video_software
            })
        }) { value -> change { it.copy(videoDecoder = value) } }
        val ffmpegAvailable = remember { app.lunatv.player.playback.FfmpegAudioSupport.available() }
        SettingChoice(stringResource(R.string.audio_decoder),
            if (ffmpegAvailable) AudioDecoder.entries else listOf(AudioDecoder.AUTO, AudioDecoder.SYSTEM),
            p.audioDecoder, { value -> stringResource(when (value) {
                AudioDecoder.AUTO -> R.string.play_auto
                AudioDecoder.SYSTEM -> R.string.decoder_system
                AudioDecoder.SOFTWARE -> R.string.decoder_audio_software
            }) }) { value -> change { it.copy(audioDecoder = value) } }
        SettingRow(stringResource(R.string.start_last_live), {
            scope.launch {
                try { settings.setResumeLastLive(!resumeLive); error = false }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = true }
            }
        }, checked = resumeLive)
        SettingRow(stringResource(R.string.decoder_fallback), { change { it.copy(decoderFallback = !it.decoderFallback) } },
            checked = p.decoderFallback)
        SettingRow(stringResource(R.string.auto_frame_rate), { change { it.copy(autoFrameRate = !it.autoFrameRate) } },
            checked = p.autoFrameRate)
        SettingsPageLink(stringResource(R.string.settings_preview_enabled), value = previewLabel(a.previewMode)) { first ->
            SettingsList(first) {
                SettingChoice(stringResource(R.string.settings_preview_enabled), PreviewMode.entries, a.previewMode,
                    { previewLabel(it) }, Modifier.focusRequester(first)) { mode ->
                    changeAppearance { it.withPreviewMode(mode) }
                }
                SettingChoice(stringResource(R.string.preview_delay),
                    if (a.previewMode == PreviewMode.AUTOMATIC) listOf(1000, 1500, 2000) else emptyList(),
                    a.previewDelayMs, { stringResource(R.string.preview_delay_value, it / 1000.0) }) { ms ->
                    changeAppearance { it.copy(previewDelayMs = ms) }
                }
                if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
            }
        }
        SettingsPageLink(stringResource(R.string.osd_audio)) { first ->
            SettingsList(first) {
                SettingChoice(stringResource(R.string.audio_output), AudioOutput.entries, p.audioOutput, { value ->
                    stringResource(when (value) {
                        AudioOutput.AUTO -> R.string.audio_output_auto
                        AudioOutput.PCM -> R.string.audio_output_pcm
                        AudioOutput.STEREO -> R.string.audio_output_stereo
                    })
                }, Modifier.focusRequester(first)) { value -> change { it.copy(audioOutput = value) } }
                SettingChoice(stringResource(R.string.audio_language), AudioLanguage.entries, p.audioLanguage, { value ->
                    stringResource(when (value) {
                        AudioLanguage.AUTO -> R.string.play_auto
                        AudioLanguage.RUSSIAN -> R.string.lang_ru
                        AudioLanguage.GERMAN -> R.string.lang_de
                        AudioLanguage.ENGLISH -> R.string.lang_en
                    })
                }) { value -> change { it.copy(audioLanguage = value) } }
                if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
            }
        }
        SettingsPageLink(stringResource(R.string.osd_subtitles)) { first ->
            SettingsList(first) {
                SettingChoice(stringResource(R.string.subtitle_language), SubtitleLanguage.entries, p.subtitleLanguage, { value ->
                    stringResource(when (value) {
                        SubtitleLanguage.OFF -> R.string.play_off
                        SubtitleLanguage.AUTO -> R.string.play_auto
                        SubtitleLanguage.RUSSIAN -> R.string.lang_ru
                        SubtitleLanguage.GERMAN -> R.string.lang_de
                        SubtitleLanguage.ENGLISH -> R.string.lang_en
                    })
                }, Modifier.focusRequester(first)) { value -> change { it.copy(subtitleLanguage = value) } }
                SettingChoice(stringResource(R.string.subtitle_text_size), SubtitleTextSize.entries, p.subtitleTextSize, { value ->
                    value.percent.toString() + "%"
                }) { value -> change { it.copy(subtitleTextSize = value) } }
                if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
            }
        }
        SettingsPageLink(stringResource(R.string.settings_group_osd)) { first ->
            SettingsList(first) {
                SettingChoice(stringResource(R.string.osd_timeout), listOf(2, 3, 5, 7, 10, 15, 20), p.osdSeconds, { value ->
                    stringResource(R.string.seconds_value, value)
                }, Modifier.focusRequester(first)) { value -> change { it.copy(osdSeconds = value) } }
                SettingChoice(stringResource(R.string.osd_opacity), listOf(50, 60, 70, 80, 90, 100), p.osdOpacity, { value ->
                    value.toString() + "%"
                }) { value -> change { it.copy(osdOpacity = value) } }
                SettingRow(stringResource(R.string.osd_on_start), { change { it.copy(osdOnStart = !it.osdOnStart) } },
                    checked = p.osdOnStart)
                SettingRow(stringResource(R.string.settings_osd_clock), { changeAppearance { it.copy(showOsdClock = !it.showOsdClock) } },
                    checked = a.showOsdClock)
                SettingRow(stringResource(R.string.settings_osd_technical), { changeAppearance { it.copy(showOsdTechnical = !it.showOsdTechnical) } },
                    checked = a.showOsdTechnical)
                SettingsPageLink(stringResource(R.string.settings_osd_actions)) { _ ->
                    val navigator = LocalSettingsPages.current
                    OsdLayoutEditor(a.osdLayout, { update -> changeAppearance { it.copy(osdLayout = update(it.osdLayout)) } }) {
                        navigator.pop()
                    }
                }
                if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
            }
        }
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuValue)
        SettingsConfirmLink(stringResource(R.string.reset_playback), stringResource(R.string.settings_confirm_reset), {
            scope.launch {
                try { settings.resetPlaybackSettings(); error = false }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = true }
            }
        })
    }
}

@Composable
private fun SettingsList(first: FocusRequester, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap), content = content)
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun previewLabel(mode: PreviewMode) = stringResource(when (mode) {
    PreviewMode.OFF -> R.string.play_off
    PreviewMode.MANUAL -> R.string.preview_manual
    PreviewMode.AUTOMATIC -> R.string.play_auto
})
