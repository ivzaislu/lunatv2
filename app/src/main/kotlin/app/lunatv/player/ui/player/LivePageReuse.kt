package app.lunatv.player.ui.player

import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideSchedule
import app.lunatv.core.PlaylistRef

/** Exact ref identity, including generation/ordinal; no cached negatives are
 * authoritative for a subsequent page read. The caller scopes by publication,
 * settings, catalogue revisions and time window. */
internal fun retainLivePage(previous: Map<PlaylistRef, GuideSchedule>,
                            refs: List<PlaylistRef>): Map<PlaylistRef, GuideSchedule> {
    require(refs.size <= 50)
    return refs.mapNotNull { ref ->
        previous[ref]?.takeIf { it.programmes.isNotEmpty() }?.let { ref to it }
    }.toMap()
}

internal fun missingLivePageRefs(refs: List<PlaylistRef>, retained: Map<PlaylistRef, GuideSchedule>,
                                 firstVisibleOffset: Int): List<PlaylistRef> {
    require(refs.size <= 50)
    val first = firstVisibleOffset.coerceIn(0, refs.size)
    return (refs.drop(first) + refs.take(first)).filterNot { it in retained }
}

internal fun mergeLivePage(previous: Map<PlaylistRef, GuideSchedule>, refs: List<PlaylistRef>,
                           incoming: List<GuideSchedule>): Map<PlaylistRef, GuideSchedule> {
    require(refs.size <= 50)
    val byKey = incoming.associateBy { it.channel }
    return refs.mapNotNull { ref ->
        (byKey[GuideChannelKey(ref.sourceId, ref.stableId)] ?: previous[ref])?.let { ref to it }
    }.toMap()
}
