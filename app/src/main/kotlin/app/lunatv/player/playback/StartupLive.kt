package app.lunatv.player.playback

import app.lunatv.core.*
import app.lunatv.player.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Local preparation only. PlaybackSession resolves the current provider stream
 * through its normal path; no saved stream address or guide construction. */
internal suspend fun AppGraph.prepareStartupLive(onSelected: (PlaylistRef) -> Unit): PlaybackLaunch? {
    if (!settings.resumeLastLive.first()) return null
    val key = library.lastLive() ?: return null
    val reader = catalogReader
    val source = reader.sources.first().firstOrNull { it.sourceId == key.sourceId } ?: return null
    val policy = settings.playlistGroups.first()[source.sourceId] ?: PlaylistGroupPolicy()
    val base = reader.index(source)
    val preferences = settings.playback.first()
    val prepared = withContext(Dispatchers.Default) {
        val index = base.withGroups(policy)
        val rows = index.filtered(null, CatalogQuery())
        val position = rows.indexOfFirst { it.ref.stableId == key.mediaId }
        if (position < 0) null
        else LiveZap(rows, source.name, reader::resolve, groups = index.groups,
            onRefSelected = onSelected, sourceIndex = index,
            visibility = LiveQueueVisibility(listOf(source), emptyMap()).updated(mapOf(source.sourceId to policy))) to position
    } ?: return null
    return prepared.first.launch(prepared.second, preferences)
}
