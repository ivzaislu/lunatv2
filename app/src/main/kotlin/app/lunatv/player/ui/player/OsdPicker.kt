package app.lunatv.player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.lunatv.player.ui.theme.LunaColors as C

internal class OsdChoice(val label: String, val selected: Boolean, val closeAfterChoose: Boolean = true, val choose: () -> Unit)

@Composable
internal fun OsdPicker(title: String, choices: List<OsdChoice>, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    val start = choices.indexOfFirst { it.selected }.coerceAtLeast(0)
    val shape = RoundedCornerShape(8.dp)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(.65f).background(C.Surface, RoundedCornerShape(14.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = C.Text, fontSize = 20.sp)
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEachIndexed { index, choice ->
                    Surface(onClick = { choice.choose(); if (choice.closeAfterChoose) close() },
                        modifier = Modifier.fillMaxWidth().then(if (index == start) Modifier.focusRequester(focus) else Modifier),
                        shape = ClickableSurfaceDefaults.shape(shape),
                        colors = ClickableSurfaceDefaults.colors(containerColor = C.Raised, focusedContainerColor = C.Focus,
                            contentColor = C.Text, focusedContentColor = C.Text),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.Accent), shape = shape)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(choice.label, Modifier.weight(1f), color = C.Text, fontSize = 15.sp)
                            if (choice.selected) Text("✓", color = C.Accent, fontSize = 18.sp)
                        }
                    }
                }
            }
        }
        LaunchedEffect(start) { runCatching { focus.requestFocus() } }
    }
}
