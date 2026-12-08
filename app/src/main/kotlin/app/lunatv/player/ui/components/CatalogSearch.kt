package app.lunatv.player.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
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

/** Persistent inline field: the catalog stays mounted while a TV keyboard is open. */
@Composable
internal fun InlineVodSearch(value: String, onChange: (String) -> Unit, onSubmit: () -> Unit,
                             onFocus: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    BasicTextField(value = value, onValueChange = { next ->
        if (next.length <= 120 && next.none { it.isISOControl() }) onChange(next)
    }, modifier = modifier.heightIn(min = 40.dp).returnFocus()
        .onFocusChanged { onFocus(it.hasFocus) }
        .lunaFocusFrame(RoundedCornerShape(6.dp), idleColor = C.Divider)
        .background(C.Surface, RoundedCornerShape(6.dp)).testTag("vod_search"),
        singleLine = true, textStyle = TextStyle(color = C.Text, fontSize = 16.sp),
        cursorBrush = SolidColor(C.Accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit(); defaultKeyboardAction(ImeAction.Search) }),
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(stringResource(R.string.source_name), color = C.Secondary, fontSize = 16.sp, maxLines = 1)
                    inner()
                }
                Canvas(Modifier.size(18.dp)) {
                    val w = 1.8.dp.toPx()
                    val c = Offset(size.width * .42f, size.height * .42f)
                    drawCircle(C.Secondary, radius = size.minDimension * .30f, center = c, style = Stroke(w))
                    drawLine(C.Secondary, Offset(size.width * .65f, size.height * .65f),
                        Offset(size.width * .90f, size.height * .90f), strokeWidth = w, cap = StrokeCap.Round)
                }
            }
        })
}
