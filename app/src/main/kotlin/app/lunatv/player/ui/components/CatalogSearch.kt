package app.lunatv.player.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.ui.theme.LunaColors as C

/** Explicit apply avoids reordering results and stealing focus during IME typing. */
@Composable
internal fun CatalogSearch(initial: String, onApply: (String) -> Unit, onCancel: () -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    BackHandler { onCancel() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_search), color = C.Text, fontSize = 17.sp)
        BasicTextField(value = draft, onValueChange = { value ->
            if (value.length <= 120 && value.none { it.isISOControl() }) draft = value
        }, modifier = Modifier.fillMaxWidth().focusRequester(focus).lunaFocusFrame(RoundedCornerShape(6.dp), idleColor = C.Divider)
            .background(C.Surface, RoundedCornerShape(6.dp)).padding(12.dp),
            singleLine = true, textStyle = TextStyle(color = C.Text, fontSize = 17.sp),
            cursorBrush = SolidColor(C.Accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(R.string.ui_apply), { onApply(draft.trim()) })
            TvButton(stringResource(R.string.ui_clear), { draft = "" })
        }
    }
}
