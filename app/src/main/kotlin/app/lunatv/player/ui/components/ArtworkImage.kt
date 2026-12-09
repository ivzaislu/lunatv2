package app.lunatv.player.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.lunatv.player.LunaApplication
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException

/** No stale bitmap when the request key changes; leaving composition cancels the HTTP call. */
@Composable
internal fun ArtworkImage(requestKey: Any, modifier: Modifier, contentScale: ContentScale = ContentScale.Fit,
                          load: suspend () -> Bitmap?, retainKey: Any? = null,
                          initial: () -> Bitmap? = { null }, retainOnFailure: Boolean = true,
                          placeholder: @Composable () -> Unit = {}) {
    // Retention is opt-in and scoped to the same media identity and configuration.
    // Never leave an old item's bitmap on a different card.
    var bitmap by remember(retainKey ?: requestKey) { mutableStateOf(initial()) }
    LaunchedEffect(requestKey, retainKey) {
        val loaded = try { load() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (loaded != null || retainKey == null || !retainOnFailure) bitmap = loaded
    }
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(C.Raised), contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current == null) placeholder()
        else Image(current.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = contentScale)
    }
}

@Composable
internal fun RemoteArtwork(scope: String, candidates: List<String?>, maxSide: Int, modifier: Modifier,
                           contentScale: ContentScale = ContentScale.Fit,
                           retainKey: Any? = null, retainOnFailure: Boolean = true,
                           placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    ArtworkImage(Triple(scope, candidates, maxSide), modifier, contentScale,
        load = { graph.artwork.load(scope, candidates, maxSide) }, retainKey = retainKey,
        initial = { graph.artwork.cachedCandidate(scope, candidates, maxSide) },
        retainOnFailure = retainOnFailure, placeholder = placeholder)
}
