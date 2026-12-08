package app.lunatv.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.lunatv.core.PlaylistRef
import app.lunatv.player.LunaApplication

/** Prefer playlist artwork; use the matched published XMLTV channel icon as fallback. */
@Composable
internal fun LiveLogo(ref: PlaylistRef, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val publication by graph.epg.revision.collectAsStateWithLifecycle()
    val feeds by graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val mappingFlow = remember(graph, ref.stableId) { graph.settings.guideMappings.map { it[ref.stableId] }.distinctUntilChanged() }
    val mapping by mappingFlow.collectAsStateWithLifecycle(initialValue = null)
    val key = listOf(ref.sourceId, ref.generation, ref.ordinal, ref.stableId, publication, feeds, mapping)
    ArtworkImage(key, modifier, load = {
        val url = graph.catalogReader.logo(ref)
        val primary = graph.artwork.load("live:${ref.sourceId}:${ref.generation}", listOf(url), 128)
        primary ?: run {
            val icon = try { graph.epg.channelIcon(ref) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            graph.artwork.load("epg-live", listOf(icon), 128)
        }
    }, placeholder = placeholder)
}
