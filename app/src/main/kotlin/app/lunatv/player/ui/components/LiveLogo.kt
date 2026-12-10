package app.lunatv.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.lunatv.core.PlaylistRef
import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.LogoOrigin
import app.lunatv.player.LunaApplication
import app.lunatv.player.AppGraph

/** All live channel surfaces share the configured logo source and existing bounded cache. */
@Composable
internal fun LiveLogo(ref: PlaylistRef, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val policyFlow = remember(graph, ref.sourceId) {
        combine(graph.settings.appearance, graph.settings.playlistLogos) { appearance, overrides ->
            overrides[ref.sourceId] ?: appearance.channelLogoSource
        }.distinctUntilChanged()
    }
    val policy by policyFlow.collectAsStateWithLifecycle(initialValue = null)
    val selected = policy ?: run {
        ArtworkImage("logo-settings-loading", modifier, load = { null }, placeholder = placeholder)
        return
    }
    val useEpg = LogoOrigin.EPG in selected.origins
    val publication = if (useEpg) graph.epg.revision.collectAsStateWithLifecycle().value else 0L
    val feeds = if (useEpg) graph.settings.guideFeeds.collectAsStateWithLifecycle(initialValue = emptyList()).value else emptyList()
    val mappingFlow = remember(graph, ref.stableId) { graph.settings.guideMappings.map { it[ref.stableId] }.distinctUntilChanged() }
    val mapping = if (useEpg) mappingFlow.collectAsStateWithLifecycle(initialValue = null).value else null
    val selectionFlow = remember(graph, ref.sourceId) {
        graph.settings.playlistGuideSelections.map { it[ref.sourceId] }.distinctUntilChanged()
    }
    val selection = if (useEpg) selectionFlow.collectAsStateWithLifecycle(initialValue = null).value else null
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
