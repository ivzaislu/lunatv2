package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun RemoteButton.label(): Int = when (this) {
    RemoteButton.MENU -> R.string.remote_menu
    RemoteButton.INFO -> R.string.remote_info
    RemoteButton.RED -> R.string.remote_red
    RemoteButton.GREEN -> R.string.remote_green
    RemoteButton.YELLOW -> R.string.remote_yellow
    RemoteButton.BLUE -> R.string.remote_blue
    RemoteButton.AUDIO -> R.string.osd_audio
    RemoteButton.SUBTITLES -> R.string.osd_subtitles
    RemoteButton.GUIDE -> R.string.guide_title
    RemoteButton.CHANNEL_UP -> R.string.remote_ch_up
    RemoteButton.CHANNEL_DOWN -> R.string.remote_ch_down
    RemoteButton.SETTINGS -> R.string.nav_settings
    RemoteButton.OK -> R.string.remote_ok
    RemoteButton.UP -> R.string.remote_up
    RemoteButton.DOWN -> R.string.remote_down
    RemoteButton.LEFT -> R.string.remote_left
    RemoteButton.RIGHT -> R.string.remote_right
}

internal fun RemoteBindingAction?.label(): Int = when (this) {
    RemoteBindingAction.OPTIONS -> R.string.remote_options
    RemoteBindingAction.SETTINGS -> R.string.nav_settings
    RemoteBindingAction.CHANNEL_LIST -> R.string.osd_channels
    RemoteBindingAction.GUIDE -> R.string.guide_title
    RemoteBindingAction.LAST_CHANNEL -> R.string.osd_last_channel
    RemoteBindingAction.NEXT_CHANNEL -> R.string.remote_next_channel
    RemoteBindingAction.PREVIOUS_CHANNEL -> R.string.remote_previous_channel
    RemoteBindingAction.INFO -> R.string.remote_information
    RemoteBindingAction.PLAY_PAUSE -> R.string.remote_play_pause
    RemoteBindingAction.STATISTICS -> R.string.osd_stats
    RemoteBindingAction.AUDIO -> R.string.osd_audio
    RemoteBindingAction.SUBTITLES -> R.string.osd_subtitles
    RemoteBindingAction.NONE, null -> R.string.remote_unassigned
}

internal fun RemoteGesture.label(): Int = when (this) {
    RemoteGesture.SINGLE -> R.string.remote_single
    RemoteGesture.DOUBLE -> R.string.remote_double
    RemoteGesture.HOLD -> R.string.remote_hold
}

@Composable
internal fun RemoteSettingsScreen(onBack: () -> Unit) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val prefs by settings.playback.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var error by remember { mutableStateOf(false) }
    fun change(update: (PlaybackPreferences) -> PlaybackPreferences) {
        scope.launch {
            try { settings.updatePlayback(update); error = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    val saved = prefs
    if (saved == null) {
        Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsPageLink(stringResource(R.string.remote_live_controls), Modifier.focusRequester(first)) { input ->
            RemoteButtonList(RemoteButton.entries.filter { it.liveOnly }, prefs ?: saved, input, error, ::change)
        }
        SettingsPageLink(stringResource(R.string.remote_button_mapping)) { input ->
            RemoteButtonList(RemoteButton.entries.filterNot { it.liveOnly }, prefs ?: saved, input, error, ::change)
        }
        SettingsConfirmLink(stringResource(R.string.remote_reset), stringResource(R.string.settings_confirm_reset),
            { change { it.resetRemoteActions() } })
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun RemoteButtonList(buttons: List<RemoteButton>, prefs: PlaybackPreferences, first: FocusRequester,
                             error: Boolean, change: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        buttons.forEachIndexed { index, button ->
            SettingsPageLink(stringResource(button.label()),
                Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                value = stringResource(prefs.remoteActions(button).single.label())) { input ->
                RemoteButtonActions(button, prefs, input, error, change)
            }
        }
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun RemoteButtonActions(button: RemoteButton, prefs: PlaybackPreferences, first: FocusRequester,
                                error: Boolean, change: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit) {
    val actions = prefs.remoteActions(button)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        RemoteGesture.entries.forEach { gesture ->
            val selected = when (gesture) {
                RemoteGesture.SINGLE -> actions.single
                RemoteGesture.DOUBLE -> actions.double
                RemoteGesture.HOLD -> actions.hold
            }
            val choices: List<RemoteBindingAction?> = if (gesture == RemoteGesture.SINGLE)
                RemoteBindingAction.entries.toList()
            else listOf(null) + RemoteBindingAction.entries.filter { it != RemoteBindingAction.NONE }
            SettingChoice(stringResource(gesture.label()), choices, selected,
                { stringResource(it.label()) },
                Modifier.then(if (gesture == RemoteGesture.SINGLE) Modifier.focusRequester(first) else Modifier)) { action ->
                change { it.withRemoteAction(button, gesture, action) }
            }
        }
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}
