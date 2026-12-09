package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T

internal enum class SettingsPage(val label: Int, val implemented: Boolean = false) {
    ROOT(R.string.nav_settings, true),
    PLAYLISTS(R.string.playlists, true),
    PLAYBACK(R.string.playback_settings, true),
    GUIDE(R.string.settings_guide, true),
    LAN_IMPORT(R.string.lan_import_title, true),
    APPEARANCE(R.string.settings_appearance, true),
    TMDB(R.string.settings_tmdb, true),
    REMOTE(R.string.settings_remote, true),
    RECORDING(R.string.settings_recording),
    PARENTAL(R.string.settings_parental),
    BACKUP(R.string.settings_backup),
    ABOUT(R.string.settings_about, true),
    DIAGNOSTICS(R.string.settings_diagnostics, true)
}

@Composable
internal fun SettingsHub(page: SettingsPage, onPage: (SettingsPage) -> Unit, busy: Boolean,
                         onPlayback: (PlaybackLaunch) -> Unit, playlists: @Composable () -> Unit) {
    val first = remember { FocusRequester() }
    var last by remember { mutableStateOf(SettingsPage.PLAYLISTS) }
    val list = rememberLazyListState()

    when (page) {
        SettingsPage.ROOT -> {
            val pages = listOf(SettingsPage.PLAYLISTS, SettingsPage.LAN_IMPORT, SettingsPage.PLAYBACK, SettingsPage.GUIDE, SettingsPage.APPEARANCE, SettingsPage.TMDB, SettingsPage.REMOTE, SettingsPage.DIAGNOSTICS, SettingsPage.ABOUT)
            val planned = SettingsPage.entries.filter { !it.implemented }
            LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                item { SettingsHeading(stringResource(R.string.settings_group_general)) }
                items(pages, key = { it.name }) { item ->
                    SettingRow(stringResource(item.label), { last = item; onPage(item) },
                        Modifier.then(if (item == last) Modifier.focusRequester(first) else Modifier),
                        enabled = !busy)
                }
                item { SettingsHeading(stringResource(R.string.settings_planned)) }
                items(planned, key = { it.name }) { item ->
                    SettingRow(stringResource(item.label), {}, symbol = "", enabled = false)
                }
            }
            LaunchedEffect(busy) {
                if (!busy) {
                    list.scrollToItem(pages.indexOf(last).coerceAtLeast(0) + 1)
                    repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect }
                }
            }
        }
        SettingsPage.PLAYLISTS -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
            Box(Modifier.weight(1f).fillMaxWidth()) { playlists() }
        }
        SettingsPage.PLAYBACK -> PlaybackSettingsScreen(onPlayback = onPlayback, onBack = { onPage(SettingsPage.ROOT) })
        SettingsPage.GUIDE -> GuideSettingsScreen()
        SettingsPage.LAN_IMPORT -> LanImportScreen()
        SettingsPage.APPEARANCE -> AppearanceScreen { onPage(SettingsPage.ROOT) }
        SettingsPage.TMDB -> TmdbSettingsScreen()
        SettingsPage.REMOTE -> RemoteSettingsScreen { onPage(SettingsPage.ROOT) }
        SettingsPage.DIAGNOSTICS -> DiagnosticsScreen()
        SettingsPage.ABOUT -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            Text("LunaTV", color = C.Text, style = T.Brand)
            Text(stringResource(R.string.settings_build_info), color = C.Secondary, style = T.MenuValue)
            Spacer(Modifier.height(8.dp))
            Image(painterResource(R.drawable.tmdb_attribution), contentDescription = "TMDB",
                modifier = Modifier.width(84.dp).aspectRatio(190.24f / 81.52f), contentScale = ContentScale.Fit)
            Text(stringResource(R.string.tmdb_attribution_notice), color = C.Text, style = T.MenuLabel)
            Text("https://www.themoviedb.org", color = C.Secondary, style = T.MenuValue)
        }
        else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            Text(stringResource(page.label), color = C.Text, style = T.PanelTitle)
            Text(stringResource(R.string.settings_not_ready), color = C.Secondary, style = T.MenuValue)
        }
    }
}
