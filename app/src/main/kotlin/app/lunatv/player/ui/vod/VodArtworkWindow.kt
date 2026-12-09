package app.lunatv.player.ui.vod

import app.lunatv.core.VodItem
import app.lunatv.core.VodKey
import app.lunatv.core.MediaKind

internal const val VOD_POSTER_COLUMNS = 7

internal fun vodRightWrap(index: Int, count: Int, hasMore: Boolean): Int? =
    (index + 1).takeIf { index >= 0 && index < count &&
        index % VOD_POSTER_COLUMNS == VOD_POSTER_COLUMNS - 1 && (it < count || hasMore) }

internal fun vodRowStart(index: Int): Int =
    if (index < 0) -1 else index / VOD_POSTER_COLUMNS * VOD_POSTER_COLUMNS

/** Only the selected row can trigger a detailed provider request. */
internal fun needsVodPreviewDetails(item: VodItem): Boolean {
    val a = item.enrichment
    val b = item.providerMetadata
    return item.overview.isNullOrBlank() ||
        (a?.genres.isNullOrEmpty() && b.genres.isEmpty()) ||
        (a?.cast.isNullOrEmpty() && b.cast.isEmpty()) ||
        (item.key.kind == MediaKind.MOVIE && ((a?.runtimeMinutes ?: b.runtimeMinutes) == null ||
            (a?.directors.isNullOrEmpty() && b.directors.isEmpty()))) ||
        item.year == null || item.rating == null || item.backdrop == null
}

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
