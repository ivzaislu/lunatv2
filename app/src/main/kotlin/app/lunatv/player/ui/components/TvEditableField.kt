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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.ui.settings.SettingRow
import app.lunatv.player.ui.settings.SettingsInputBack
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.lunaFrame

/** The editor occupies exactly the original row. Idle is a remote action, not
 * an input target. OK activates the field; Done/Back or leaving the active
 * field finishes editing. No dialog, extra window or separate Apply button. */
@Composable
internal fun TvEditableField(label: String, value: String, onChange: (String) -> Unit,
                             modifier: Modifier = Modifier, secret: Boolean = false,
                             enabled: Boolean = true, placeholder: String? = null) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var hadFocus by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val currentChange by rememberUpdatedState(onChange)
    fun finish(restoreFocus: Boolean) {
        if (!editing) return
        val next = draft
        editing = false
        hadFocus = false
        draft = ""
        keyboard?.hide()
        if (next != value) currentChange(next)
        restore = restoreFocus
    }
    SettingsInputBack(editing) { finish(true) }
    val display = if (value.isBlank()) placeholder ?: stringResource(R.string.playlist_not_set)
        else if (secret) "••••••••" else value
    if (!editing) {
        SettingRow(label, { draft = value; hadFocus = false; editing = true },
            modifier.focusRequester(row), value = display, enabled = enabled)
    } else {
        Column(modifier.fillMaxWidth().heightIn(min = D.ButtonHeight)
            .background(C.Focus, D.ButtonShape).lunaFrame(D.ButtonShape, true)
            .padding(horizontal = D.PanelPadding, vertical = D.ListRowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(D.ListLabelGap)) {
            Text(label, color = C.Text, style = T.MenuLabel, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            BasicTextField(draft, { if (it.length <= 8192) draft = it },
                modifier = Modifier.fillMaxWidth().focusRequester(input)
                    .onFocusChanged {
                        if (it.isFocused) hadFocus = true
                        else if (hadFocus && editing) finish(false)
                    },
                singleLine = true, textStyle = T.MenuValue.copy(color = C.Text),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                cursorBrush = SolidColor(C.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                    imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish(true) }))
        }
    }
    LaunchedEffect(editing) {
        if (editing) {
            withFrameNanos {}
            input.requestFocus()
            withFrameNanos {}
            if (editing && hadFocus) keyboard?.show()
        }
    }
    LaunchedEffect(restore) {
        if (restore) {
            withFrameNanos {}
            runCatching { row.requestFocus() }
            restore = false
        }
    }
    LaunchedEffect(enabled) { if (!enabled && editing) finish(false) }
}
