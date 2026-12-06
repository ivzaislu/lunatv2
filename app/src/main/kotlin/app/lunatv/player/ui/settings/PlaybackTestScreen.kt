package app.lunatv.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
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
import app.lunatv.player.ui.theme.LunaColors as C

@Composable
internal fun PlaybackTestScreen(prefs: PlaybackPreferences, onPlayback: (PlaybackLaunch) -> Unit, onBack: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(true) }
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.test_playback), color = C.Text, fontSize = 22.sp)
        Text(stringResource(R.string.test_stream_hint), color = C.Secondary, fontSize = 13.sp)
        BasicTextField(url, { if (it.length <= 8192) url = it }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp), cursorBrush = SolidColor(C.Accent),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .border(1.dp, if (focused) C.Accent else C.Divider).background(C.Surface).padding(10.dp))
        TvButton(stringResource(R.string.test_stream_kind, stringResource(if (live) R.string.test_kind_live else R.string.test_kind_video)), { live = !live })
        Text(stringResource(R.string.test_kind_hint), color = C.Secondary, fontSize = 13.sp)
        TvButton(stringResource(R.string.test_play), {
            val kind = if (live) PlaybackKind.LIVE else PlaybackKind.VOD
            onPlayback(PlaybackLaunch(PlaybackRequest.direct(PlayableStream(url.trim()), kind), prefs))
            url = ""
        }, enabled = url.isNotBlank())
        TvButton(stringResource(R.string.back), onBack)
    }
}
