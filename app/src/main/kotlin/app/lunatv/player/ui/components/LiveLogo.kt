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
import app.lunatv.player.data.LiveLogoSettings
import app.lunatv.player.data.artwork.LiveLogoRequest
import kotlinx.coroutines.flow.first

/** All live channel surfaces share the configured logo source and existing bounded cache. */
@Composable
internal fun LiveLogo(ref: PlaylistRef, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val state by graph.liveLogoSettings.collectAsStateWithLifecycle()
    val versions by graph.liveLogoVersions.collectAsStateWithLifecycle()
    val version = versions[ref.sourceId]?.takeIf { it.generation == ref.generation }
    val settings = state ?: run {
        ArtworkImage("logo-settings-loading", modifier, load = { null }, showBackdrop = false, placeholder = placeholder)
        return
    }
    if (version == null) {
        ArtworkImage("logo-catalog-loading", modifier, load = { null }, showBackdrop = false, placeholder = placeholder)
        return
    }
    val selected = settings.policy(ref.sourceId)
    val useEpg = LogoOrigin.EPG in selected.origins
    val publication = if (useEpg) graph.epg.revision.collectAsStateWithLifecycle().value else 0L
    val request = logoRequest(ref, selected, settings, publication, version.revision)
    ArtworkImage(request, modifier, retainKey = request.copy(publication = 0L), retainOnFailure = false,
        initial = { graph.artwork.cachedLive(request) }, load = {
            loadLiveLogo(graph, ref, selected, request = request)
        }, showBackdrop = false, placeholder = placeholder)
}

private fun logoRequest(ref: PlaylistRef, selected: ChannelLogoSource, settings: LiveLogoSettings,
                        publication: Long, connectionRevision: String): LiveLogoRequest {
    val useEpg = LogoOrigin.EPG in selected.origins
    return LiveLogoRequest(ref.sourceId, ref.generation, ref.ordinal, ref.stableId, selected,
        if (useEpg) settings.feeds else emptyList(),
        if (useEpg) settings.mappings[ref.stableId] else null,
        if (useEpg) settings.selections[ref.sourceId] else null,
        if (useEpg) publication else 0L, connectionRevision)
}

/** Shared path for visible rows and bounded cache-only lookahead. */
internal suspend fun loadLiveLogo(graph: AppGraph, ref: PlaylistRef, selected: ChannelLogoSource,
                                 cacheOnly: Boolean = false, request: LiveLogoRequest? = null): android.graphics.Bitmap? {
    val settings = graph.liveLogoSettings.value ?: graph.settings.liveLogoSettings.first()
    val version = graph.liveLogoVersions.value[ref.sourceId]?.takeIf { it.generation == ref.generation }
        ?: return null
    val key = request ?: logoRequest(ref, selected, settings, graph.epg.revision.value, version.revision)
    fun current(): Boolean {
        val state = graph.liveLogoSettings.value ?: settings
        val latest = graph.liveLogoVersions.value[ref.sourceId] ?: return false
        return latest.generation == ref.generation && state.policy(ref.sourceId) == selected &&
            logoRequest(ref, selected, state, graph.epg.revision.value, latest.revision) == key
    }
    if (!current()) return null
    // Immediate composition reads are RAM-only. On a resolved route hit,
    // verify the current publication/revision once, without reading image metadata.
    val bitmap = graph.artwork.loadLive(key, cacheOnly, stillCurrent = ::current,
        validateCached = { graph.catalogReader.isPublished(ref, key.connectionRevision) }) { origin ->
        when (origin) {
            LogoOrigin.PLAYLIST -> graph.catalogReader.logo(ref)
            LogoOrigin.EPG -> try { graph.epg.channelIcon(ref) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
        }
    }
    return bitmap.takeIf { current() }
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
