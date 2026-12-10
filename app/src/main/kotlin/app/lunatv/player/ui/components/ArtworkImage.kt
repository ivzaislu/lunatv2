package app.lunatv.player.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

/** A transparent live logo needs no background draw at all. Preserve the
 * existing raised artwork placeholder for non-fading VOD and other images. */
internal fun Modifier.artworkBackdrop(showBackdrop: Boolean, fadeMillis: Int): Modifier =
    if (showBackdrop && fadeMillis <= 0) background(C.Raised) else this

/** Common result delivery for static and fading images. A canceled request
 * must not publish a late bitmap; a retained image survives a permitted miss. */
internal suspend fun <T> deliverArtworkResult(load: suspend () -> T?, retainOnMiss: Boolean,
                                              deliver: suspend (T?) -> Unit) {
    val loaded = try { load() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    currentCoroutineContext().ensureActive()
    if (loaded != null || !retainOnMiss) deliver(loaded)
}

/** No stale bitmap when the request key changes; leaving composition cancels the HTTP call. */
@Composable
internal fun ArtworkImage(requestKey: Any, modifier: Modifier, contentScale: ContentScale = ContentScale.Fit,
                          load: suspend () -> Bitmap?, retainKey: Any? = null,
                          initial: () -> Bitmap? = { null }, retainOnFailure: Boolean = true,
                          fadeMillis: Int = 0, showBackdrop: Boolean = true, placeholder: @Composable () -> Unit = {}) {
    // Retention is opt-in and scoped to the same media identity and configuration.
    // Never leave an old item's bitmap on a different card.
    val visualKey = retainKey ?: requestKey
    var bitmap by remember(visualKey) { mutableStateOf(initial()) }
    val retainOnMiss = retainKey != null && retainOnFailure
    Box(modifier.clip(RoundedCornerShape(4.dp)).artworkBackdrop(showBackdrop, fadeMillis),
        contentAlignment = Alignment.Center) {
        if (fadeMillis <= 0) {
            // Live picons (and other static artwork): one bitmap state, no
            // previous frame, Animatable or extra opacity graphics layer.
            LaunchedEffect(requestKey, retainKey, fadeMillis, retainOnMiss) {
                deliverArtworkResult(load, retainOnMiss) { bitmap = it }
            }
            val current = bitmap
            if (current == null) placeholder()
            else Image(remember(current) { current.asImageBitmap() }, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        } else {
            // Only callers requesting a fade own the animation and old frame.
            var previous by remember(visualKey) { mutableStateOf<Bitmap?>(null) }
            val progress = remember(visualKey) { Animatable(1f) }
            LaunchedEffect(requestKey, retainKey, fadeMillis, retainOnMiss) {
                deliverArtworkResult(load, retainOnMiss) { loaded ->
                    if (bitmap === loaded) {
                        if (progress.value < 1f || previous != null) {
                            progress.animateTo(1f, tween(fadeMillis))
                            previous = null
                        }
                    } else {
                        // At most two decoded frames; a new request cancels the
                        // animation but keeps the pair until its replacement arrives.
                        previous = bitmap
                        progress.snapTo(0f)
                        bitmap = loaded
                        progress.animateTo(1f, tween(fadeMillis))
                        previous = null
                    }
                }
            }
            val old = previous
            val current = bitmap
            if (current == null && old == null) placeholder()
            if (old != null) Image(old.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (current == null) 1f - progress.value else 1f },
                contentScale = contentScale)
            if (current != null) Image(current.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = progress.value },
                contentScale = contentScale)
        }
    }
}

@Composable
internal fun RemoteArtwork(scope: String, candidates: List<String?>, maxSide: Int, modifier: Modifier,
                           contentScale: ContentScale = ContentScale.Fit,
                           retainKey: Any? = null, retainOnFailure: Boolean = true, fadeMillis: Int = 0,
                           loadDelayMs: Long = 0L, backgroundVod: Boolean = false, prefetch: Boolean = false,
                           observeVodCache: Boolean = false,
                           placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    ArtworkImage(Triple(scope, candidates, maxSide), modifier, contentScale,
        load = {
            graph.artwork.cachedCandidate(scope, candidates, maxSide) ?: run {
                if (loadDelayMs > 0) delay(loadDelayMs)
                graph.artwork.load(scope, candidates, maxSide, backgroundVod = backgroundVod, prefetch = prefetch)
                    ?: if (observeVodCache) graph.artwork.awaitVodCandidate(scope, candidates, maxSide) else null
            }
        }, retainKey = retainKey,
        initial = { graph.artwork.cachedCandidate(scope, candidates, maxSide) },
        retainOnFailure = retainOnFailure, fadeMillis = fadeMillis, placeholder = placeholder)
}
