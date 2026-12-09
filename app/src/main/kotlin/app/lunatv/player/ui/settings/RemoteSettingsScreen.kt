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
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RemoteSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = (context.applicationContext as LunaApplication).graph.settings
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
    LaunchedEffect(prefs != null) { if (prefs != null) { withFrameNanos {}; runCatching { first.requestFocus() } } }
    val saved = prefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Text(stringResource(R.string.remote_mapping_hint), color = C.Secondary, style = T.MenuValue)
        if (saved != null) {
            RemoteButton.entries.forEach { button ->
                val label = stringResource(when (button) {
                    RemoteButton.MENU -> R.string.remote_menu
                    RemoteButton.INFO -> R.string.remote_info
                    RemoteButton.RED -> R.string.remote_red
                    RemoteButton.GREEN -> R.string.remote_green
                    RemoteButton.YELLOW -> R.string.remote_yellow
                    RemoteButton.BLUE -> R.string.remote_blue
                    RemoteButton.AUDIO -> R.string.osd_audio
                    RemoteButton.SUBTITLES -> R.string.osd_subtitles
                })

                SettingsPageLink(label,
                    Modifier.then(if (button == RemoteButton.MENU) Modifier.focusRequester(first) else Modifier)) { firstGesture ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                    RemoteGesture.entries.forEach { gesture ->
                        val actions = (prefs ?: saved).remoteActions(button)
                        val selected = when (gesture) {
                            RemoteGesture.SINGLE -> actions.single
                            RemoteGesture.DOUBLE -> actions.double
                            RemoteGesture.HOLD -> actions.hold
                        }
                    val pressLabel = stringResource(when (gesture) {
                        RemoteGesture.SINGLE -> R.string.remote_single
                        RemoteGesture.DOUBLE -> R.string.remote_double
                        RemoteGesture.HOLD -> R.string.remote_hold
                    })

                        val choices: List<RemoteBindingAction?> = if (gesture == RemoteGesture.SINGLE)
                            RemoteBindingAction.entries.toList()
                            else listOf(null) + RemoteBindingAction.entries.filter { it != RemoteBindingAction.NONE }
                        SettingChoice(pressLabel, choices, selected, { action ->
                    stringResource(when (action) {
                        RemoteBindingAction.OPTIONS -> R.string.remote_options
                        RemoteBindingAction.SETTINGS -> R.string.nav_settings
                        RemoteBindingAction.CHANNEL_LIST -> R.string.osd_channels
                        RemoteBindingAction.GUIDE -> R.string.guide_title
                        RemoteBindingAction.LAST_CHANNEL -> R.string.osd_last_channel
                        RemoteBindingAction.INFO -> R.string.remote_information
                        RemoteBindingAction.PLAY_PAUSE -> R.string.remote_play_pause
                        RemoteBindingAction.STATISTICS -> R.string.osd_stats
                        RemoteBindingAction.AUDIO -> R.string.osd_audio
                        RemoteBindingAction.SUBTITLES -> R.string.osd_subtitles
                        RemoteBindingAction.NONE, null -> R.string.remote_unassigned
                    })
                        }, Modifier.then(if (gesture == RemoteGesture.SINGLE) Modifier.focusRequester(firstGesture) else Modifier)) { action ->
                            change { it.withRemoteAction(button, gesture, action) }
                        }
                    }
                    }
                    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { firstGesture.requestFocus() } }
                }
            }
            var confirm by remember { mutableStateOf(false) }
            SettingsLocalBack(confirm) { confirm = false }
            SettingRow(stringResource(R.string.remote_reset), { confirm = !confirm })
            if (confirm) {
                SettingRow(stringResource(R.string.settings_confirm_reset), { change { it.resetRemoteActions() }; confirm = false })
                SettingRow(stringResource(R.string.cancel), { confirm = false })
            }
        } else Text(stringResource(R.string.settings_loading), color = C.Secondary, style = T.MenuValue)
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text, style = T.MenuLabel)
    }
}
