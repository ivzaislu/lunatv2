package app.lunatv.player.ui.vod

import app.lunatv.core.VodItem
import app.lunatv.core.VodKey

/** Display state only; the API repository owns the timed metadata cache. */
internal data class VisibleVodArtwork(val poster: String?, val backdrop: String?)

/** Compose keys include source identity; media IDs may overlap across playlists. */
internal fun vodGridKey(key: VodKey): String =
    "${key.sourceId.length}:${key.sourceId}:${key.mediaId}"

/** The lazy grid can report old indices during a list change. Validate its keys
 * and keep the focused item first, without indexing or copying the whole catalog. */
internal fun visibleVodArtworkRows(rows: List<VodItem>, visible: List<Pair<Int, Any>>,
                                  focused: VodKey?): List<VodItem> {
    val window = visible.mapNotNull { (index, key) ->
        rows.getOrNull(index)?.takeIf { vodGridKey(it.key) == key }
    }.distinctBy { it.key }
    val first = window.firstOrNull { it.key == focused }
    return (if (first == null) window else listOf(first) + window.filterNot { it.key == first.key }).take(32)
}
