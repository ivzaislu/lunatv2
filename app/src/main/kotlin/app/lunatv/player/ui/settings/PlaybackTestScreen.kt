package app.lunatv.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.playback.PlaybackLaunch
import app.lunatv.player.playback.PlaybackRequest
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T

@Composable
internal fun PlaybackTestScreen(prefs: PlaybackPreferences, onPlayback: (PlaybackLaunch) -> Unit,
                                first: androidx.compose.ui.focus.FocusRequester, onBack: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Text(stringResource(R.string.test_stream_hint), color = C.Secondary, style = T.MenuValue)
        app.lunatv.player.ui.components.TvEditableField(stringResource(R.string.source_address),
            url, { url = it }, androidx.compose.ui.Modifier.focusRequester(first), secret = true)
        SettingChoice(stringResource(R.string.settings_test_stream_type), listOf(true, false), live,
            { stringResource(if (it) R.string.test_kind_live else R.string.test_kind_video) }) { live = it }
        Text(stringResource(R.string.test_kind_hint), color = C.Secondary, style = T.MenuValue)
        TvButton(stringResource(R.string.test_play), {
            val kind = if (live) PlaybackKind.LIVE else PlaybackKind.VOD
            onPlayback(PlaybackLaunch(PlaybackRequest.direct(PlayableStream(url.trim()), kind), prefs))
            url = ""
        }, enabled = url.isNotBlank())
    }
}
