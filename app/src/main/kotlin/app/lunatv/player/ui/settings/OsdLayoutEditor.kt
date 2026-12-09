package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.OsdLayout
import app.lunatv.player.R
import app.lunatv.player.ui.components.CompactAction
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
private fun actionLabel(id: String): String = when (id) {
    "backward" -> "−10 s"
    "forward" -> "+10 s"
    else -> stringResource(when (id) {
        "transport" -> R.string.remote_play_pause
        "channels" -> R.string.osd_channels
        "guide" -> R.string.guide_title
        "last" -> R.string.osd_last_channel
        "audio" -> R.string.osd_audio
        "subtitles" -> R.string.osd_subtitles
        "picture" -> R.string.picture_mode
        "quality" -> R.string.osd_quality
        "speed" -> R.string.vod_speed
        "stats" -> R.string.osd_stats
        "favorite" -> R.string.ui_add_favorite
        "reconnect" -> R.string.osd_reconnect
        "settings" -> R.string.nav_settings
        else -> R.string.test_stop
    })
}

@Composable
internal fun OsdLayoutEditor(layout: OsdLayout, update: ((OsdLayout) -> OsdLayout) -> Unit, onClose: () -> Unit) {
    val safe = layout.normalized()
    val first = remember { FocusRequester() }
    var confirm by remember { mutableStateOf(false) }
    SettingsLocalBack(true) { if (confirm) confirm = false else onClose() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsHeading(stringResource(R.string.settings_osd_actions))
        Text(stringResource(R.string.settings_osd_actions_hint), color = C.Secondary, style = T.MenuValue)
        safe.order.forEachIndexed { index, id ->
            key(id) {
                val required = id in OsdLayout.REQUIRED
                val visible = id !in safe.hidden
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingRow(actionLabel(id), { if (!required) update { it.toggle(id) } },
                        Modifier.weight(1f).then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                        value = if (required) stringResource(R.string.settings_osd_required) else null,
                        checked = visible, enabled = !required)
                    CompactAction("↑", stringResource(R.string.settings_move_up), { if (index > 0) update { it.move(id, -1) } })
                    CompactAction("↓", stringResource(R.string.settings_move_down), { if (index < safe.order.lastIndex) update { it.move(id, 1) } })
                }
            }
        }
        SettingRow(stringResource(R.string.settings_osd_reset), { confirm = !confirm })
        if (confirm) {
            SettingRow(stringResource(R.string.settings_confirm_reset), { update { OsdLayout() }; confirm = false })
            SettingRow(stringResource(R.string.cancel), { confirm = false })
        }
    }
    LaunchedEffect(Unit) { repeat(10) { withFrameNanos {}; if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect } }
}
