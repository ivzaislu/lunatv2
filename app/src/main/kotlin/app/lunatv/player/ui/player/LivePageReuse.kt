package app.lunatv.player.ui.player

import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideSchedule
import app.lunatv.core.PlaylistRef

// PlaylistRef deliberately has reference equality. Reuse by its four published
// identity fields, never by channel title or stableId alone.
private data class LivePageIdentity(val source: String, val generation: String,
                                    val ordinal: Int, val stableId: String)
private fun PlaylistRef.pageIdentity() = LivePageIdentity(sourceId, generation, ordinal, stableId)

/** Exact ref identity, including generation/ordinal; no cached negatives are
 * authoritative for a subsequent page read. The caller scopes by publication,
 * settings, catalogue revisions and time window. */
internal fun retainLivePage(previous: Map<PlaylistRef, GuideSchedule>,
                            refs: List<PlaylistRef>): Map<PlaylistRef, GuideSchedule> {
    require(refs.size <= 50)
    val byIdentity = previous.entries.associate { it.key.pageIdentity() to it.value }
    return refs.mapNotNull { ref ->
        byIdentity[ref.pageIdentity()]?.takeIf { it.programmes.isNotEmpty() }?.let { ref to it }
    }.toMap()
}

internal fun missingLivePageRefs(refs: List<PlaylistRef>, retained: Map<PlaylistRef, GuideSchedule>,
                                 firstVisibleOffset: Int): List<PlaylistRef> {
    require(refs.size <= 50)
    val first = firstVisibleOffset.coerceIn(0, refs.size)
    val retainedIds = retained.keys.mapTo(HashSet()) { it.pageIdentity() }
    return (refs.drop(first) + refs.take(first)).filterNot { it.pageIdentity() in retainedIds }
}

internal fun mergeLivePage(previous: Map<PlaylistRef, GuideSchedule>, refs: List<PlaylistRef>,
                           incoming: List<GuideSchedule>): Map<PlaylistRef, GuideSchedule> {
    require(refs.size <= 50)
    val byKey = incoming.associateBy { it.channel }
    val byIdentity = previous.entries.associate { it.key.pageIdentity() to it.value }
    return refs.mapNotNull { ref ->
        (byKey[GuideChannelKey(ref.sourceId, ref.stableId)] ?: byIdentity[ref.pageIdentity()])?.let { ref to it }
    }.toMap()
}
