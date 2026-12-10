package app.lunatv.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.lunatv.core.PlaylistRef
import app.lunatv.core.PlaylistListing
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.LogoOrigin
import app.lunatv.player.LunaApplication
import app.lunatv.player.AppGraph

/** All live channel surfaces share the configured logo source and existing bounded cache. */
@Composable
internal fun LiveLogo(ref: PlaylistRef, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val state by graph.liveLogoSettings.collectAsStateWithLifecycle()
    val settings = state ?: run {
        ArtworkImage("logo-settings-loading", modifier, load = { null }, placeholder = placeholder)
        return
    }
    val selected = settings.policy(ref.sourceId)
    val useEpg = LogoOrigin.EPG in selected.origins
    val publication = if (useEpg) graph.epg.revision.collectAsStateWithLifecycle().value else 0L
    val feeds = if (useEpg) settings.feeds else emptyList()
    val mapping = if (useEpg) settings.mappings[ref.stableId] else null
    val selection = if (useEpg) settings.selections[ref.sourceId] else null
    val visualKey = listOf(ref.sourceId, ref.generation, ref.ordinal, ref.stableId, selected, feeds, mapping, selection)
    val key = visualKey + publication
    ArtworkImage(key, modifier, retainKey = visualKey, retainOnFailure = false, load = {
        loadLiveLogo(graph, ref, selected)
    }, placeholder = placeholder)
}

/** Shared path for visible rows and bounded cache-only lookahead. */
internal suspend fun loadLiveLogo(graph: AppGraph, ref: PlaylistRef, selected: ChannelLogoSource,
                                 cacheOnly: Boolean = false): android.graphics.Bitmap? =
    selected.firstAvailable { origin ->
        when (origin) {
            LogoOrigin.PLAYLIST -> graph.artwork.load("live:${ref.sourceId}:${ref.generation}",
                listOf(graph.catalogReader.logo(ref)), 128, channelLogo = true, cacheOnly = cacheOnly)
            LogoOrigin.EPG -> {
                val icon = try { graph.epg.channelIcon(ref) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                graph.artwork.load("epg-live", listOf(icon), 128, channelLogo = true, cacheOnly = cacheOnly)
            }
        }
    }

/** Shared, local-only lookahead for both scroll directions and all live list
 * surfaces. It never queues HTTP, and moving the viewport cancels old work. */
@Composable
internal fun LiveLogoLookahead(rows: List<PlaylistListing>, list: LazyListState, enabled: Boolean) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    LaunchedEffect(graph, rows, list, enabled) {
        if (!enabled) return@LaunchedEffect
        var previousFirst = -1
        snapshotFlow {
            val items = list.layoutInfo.visibleItemsInfo
            (items.firstOrNull()?.index ?: -1) to (items.lastOrNull()?.index ?: -1)
        }.collectLatest { (first, last) ->
            if (first < 0 || last < first) return@collectLatest
            val forward = first >= previousFirst
            previousFirst = first
            delay(150)
            val settings = graph.liveLogoSettings.value ?: return@collectLatest
            if (!settings.appearance.showChannelLogos) return@collectLatest
            for (distance in 1..8) {
                val indices = if (forward) listOf(last + distance, first - distance)
                    else listOf(first - distance, last + distance)
                for (index in indices) {
                    val ref = rows.getOrNull(index)?.ref ?: continue
                    try { loadLiveLogo(graph, ref, settings.policy(ref.sourceId), cacheOnly = true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Optional local lookahead. */ }
                }
            }
        }
    }
}
