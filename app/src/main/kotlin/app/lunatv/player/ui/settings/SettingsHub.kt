package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C

internal enum class SettingsPage(val label: Int, val implemented: Boolean = false) {
    ROOT(R.string.nav_settings, true),
    PLAYLISTS(R.string.playlists, true),
    PLAYBACK(R.string.playback_settings, true),
    GUIDE(R.string.settings_guide),
    APPEARANCE(R.string.settings_appearance, true),
    TMDB(R.string.settings_tmdb),
    REMOTE(R.string.settings_remote, true),
    RECORDING(R.string.settings_recording),
    PARENTAL(R.string.settings_parental),
    BACKUP(R.string.settings_backup),
    ABOUT(R.string.settings_about, true)
}

@Composable
internal fun SettingsHub(page: SettingsPage, onPage: (SettingsPage) -> Unit, busy: Boolean,
                         onPlayback: (PlaybackLaunch) -> Unit, playlists: @Composable () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(page, busy) {
        if (!busy && page == SettingsPage.ROOT) runCatching { first.requestFocus() }
    }
    when (page) {
        SettingsPage.ROOT -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SettingsPage.entries.filter { it != SettingsPage.ROOT }, key = { it.name }) { item ->
                TvButton(
                    stringResource(item.label) + if (item.implemented) "" else " · " + stringResource(R.string.settings_planned),
                    { onPage(item) },
                    modifier = Modifier.fillMaxWidth().then(if (item == SettingsPage.PLAYLISTS) Modifier.focusRequester(first) else Modifier),
                    enabled = !busy
                )
            }
        }
        SettingsPage.PLAYLISTS -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(R.string.back), { onPage(SettingsPage.ROOT) }, enabled = !busy)
            Box(Modifier.weight(1f).fillMaxWidth()) { playlists() }
        }
        SettingsPage.PLAYBACK -> PlaybackSettingsScreen(onPlayback = onPlayback, onBack = { onPage(SettingsPage.ROOT) })
        SettingsPage.APPEARANCE -> AppearanceScreen { onPage(SettingsPage.ROOT) }
        SettingsPage.REMOTE -> RemoteSettingsScreen { onPage(SettingsPage.ROOT) }
        SettingsPage.ABOUT -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("LunaTV", color = C.Text, fontSize = 24.sp)
            Text(stringResource(R.string.settings_build_info), color = C.Secondary, fontSize = 15.sp)
            TvButton(stringResource(R.string.back), { onPage(SettingsPage.ROOT) })
        }
        else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(page.label), color = C.Text, fontSize = 23.sp)
            Text(stringResource(R.string.settings_not_ready), color = C.Secondary, fontSize = 15.sp)
            TvButton(stringResource(R.string.back), { onPage(SettingsPage.ROOT) })
        }
    }
}
