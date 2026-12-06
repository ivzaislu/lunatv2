package app.lunatv.player.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
internal fun AppearanceScreen(onBack: () -> Unit) {
    val settings = (LocalContext.current.applicationContext as LunaApplication).graph.settings
    val columns by settings.vodColumns.collectAsStateWithLifecycle(initialValue = 8)
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_poster_columns), color = C.Text)
        (5..8).forEach { n ->
            TvButton(n.toString(), { scope.launch {
                try { settings.setVodColumns(n); failed = false }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            } }, Modifier.fillMaxWidth(), selected = columns == n)
        }
        if (failed) Text(stringResource(R.string.source_storage_error), color = C.Secondary)
        TvButton(stringResource(R.string.back), onBack)
    }
}
