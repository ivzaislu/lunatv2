package app.lunatv.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.lunatv.core.PlaylistRef
import app.lunatv.player.LunaApplication

/** Resolve the artwork URL from the current encrypted generation, using the existing cache. */
@Composable
internal fun LiveLogo(ref: PlaylistRef, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    ArtworkImage(ref, modifier, load = {
        val url = graph.catalogReader.logo(ref)
        graph.artwork.load("live:${ref.sourceId}:${ref.generation}", listOf(url), 128)
    }, placeholder = placeholder)
}
