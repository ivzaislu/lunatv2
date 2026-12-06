package app.lunatv.player.ui.vod

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface VodLoad<out T> {
    data object Loading : VodLoad<Nothing>
    data object Failed : VodLoad<Nothing>
    data class Ready<T>(val data: T) : VodLoad<T>
}

/** Replacing any request key immediately replaces old state. Disposed loads cannot update new state. */
@Composable
internal fun <T> loadVod(vararg keys: Any?, load: suspend () -> T): VodLoad<T> {
    var state by remember(*keys) { mutableStateOf<VodLoad<T>>(VodLoad.Loading) }
    LaunchedEffect(*keys) {
        try {
            state = VodLoad.Ready(withContext(Dispatchers.IO) { load() })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state = VodLoad.Failed
        }
    }
    return state
}
