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
    BackHandler { onBack() }
    fun change(update: (PlaybackPreferences) -> PlaybackPreferences) {
        scope.launch {
            try { settings.updatePlayback(update); error = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    LaunchedEffect(prefs != null) { if (prefs != null) first.requestFocus() }
    val saved = prefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_remote), color = C.Text, fontSize = 23.sp)
        Text(stringResource(R.string.remote_mapping_hint), color = C.Secondary)
        if (saved != null) {
            RemoteButton.entries.forEach { button ->
                val selected = if (button == RemoteButton.MENU) saved.menuAction else saved.infoAction
                val label = stringResource(if (button == RemoteButton.MENU) R.string.remote_menu else R.string.remote_info)
                val actionLabel = stringResource(when (selected) {
                    RemoteBindingAction.OPTIONS -> R.string.remote_options
                    RemoteBindingAction.INFO -> R.string.remote_information
                    RemoteBindingAction.PLAY_PAUSE -> R.string.remote_play_pause
                    RemoteBindingAction.STATISTICS -> R.string.osd_stats
                })
                TvButton(label + ": " + actionLabel, {
                    change { current ->
                        val actual = if (button == RemoteButton.MENU) current.menuAction else current.infoAction
                        val next = RemoteBindingAction.entries[(actual.ordinal + 1) % RemoteBindingAction.entries.size]
                        if (button == RemoteButton.MENU) current.copy(menuAction = next) else current.copy(infoAction = next)
                    }
                }, Modifier.fillMaxWidth().then(if (button == RemoteButton.MENU) Modifier.focusRequester(first) else Modifier))
            }
            TvButton(stringResource(R.string.remote_reset), {
                change { it.copy(menuAction = RemoteButton.MENU.defaultAction, infoAction = RemoteButton.INFO.defaultAction) }
            })
        } else Text(stringResource(R.string.settings_loading), color = C.Secondary)
        if (error) Text(stringResource(R.string.source_storage_error), color = C.Text)
        TvButton(stringResource(R.string.back), onBack)
    }
}
