package app.lunatv.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.lunaFocusFrame
import kotlinx.coroutines.flow.first

/** Idle state has no text input node at all. Only explicit OK opens the editor.
 * Draft is local and is committed once, never on each keystroke. */
@Composable
internal fun TvEditableField(label: String, value: String, onChange: (String) -> Unit,
                             modifier: Modifier = Modifier, secret: Boolean = false,
                             enabled: Boolean = true, placeholder: String? = null) {
    var editing by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val currentChange by rememberUpdatedState(onChange)
    val display = if (value.isBlank()) placeholder ?: stringResource(R.string.playlist_not_set)
        else if (secret) "••••••••" else value
    SettingRow(label, { editing = true }, modifier.focusRequester(row),
        value = display, enabled = enabled, symbol = "›")
    if (editing) {
        TvTextEditor(label, value, secret, onCancel = { editing = false; restore = true },
            onCommit = { next -> currentChange(next); editing = false; restore = true })
    }
    LaunchedEffect(editing, restore) {
        if (!editing && restore) {
            snapshotFlow { window.isWindowFocused }.first { it }
            repeat(6) { withFrameNanos {}; if (runCatching { val result: Any? = row.requestFocus(); result != false }.getOrDefault(false)) {
                restore = false; return@LaunchedEffect
            } }
            restore = false
        }
    }
}

@Composable
private fun TvTextEditor(label: String, initial: String, secret: Boolean,
                         onCancel: () -> Unit, onCommit: (String) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(dismissOnClickOutside = false)) {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val window = LocalWindowInfo.current
        fun commit() { keyboard?.hide(); onCommit(draft) }
        Column(Modifier.widthIn(max = D.DetailPanelWidth).fillMaxWidth()
            .background(C.Navigation, D.ButtonShape).padding(D.DrawerPadding),
            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
            Text(label, color = C.Text, style = T.PanelTitle)
            BasicTextField(draft, { if (it.length <= 8192) draft = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).lunaFocusFrame(idleColor = C.Divider)
                    .background(C.Surface, D.ButtonShape).padding(D.PanelPadding),
                singleLine = true, textStyle = T.FieldValue.copy(color = C.Text),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                cursorBrush = SolidColor(C.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                    imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }))
            SettingRow(stringResource(R.string.save_source), ::commit)
        }
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos {}
            focus.requestFocus()
            withFrameNanos {}
            keyboard?.show()
        }
    }
}
