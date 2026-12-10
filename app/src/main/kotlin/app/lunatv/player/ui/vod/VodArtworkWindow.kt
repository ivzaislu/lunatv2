package app.lunatv.player.ui.vod

import app.lunatv.core.VodItem
import app.lunatv.core.VodKey
import app.lunatv.core.MediaKind
import app.lunatv.core.ArtworkPolicy
import app.lunatv.core.TmdbEnrichmentPolicy
import app.lunatv.core.TmdbField
import app.lunatv.core.TmdbFieldMode

internal const val VOD_POSTER_COLUMNS = 7

/** A preferred TMDB poster must be resolved first; provider/MISSING modes
 * can show a valid catalogue URL while optional metadata is being prepared. */
internal fun canShowProviderPoster(configReady: Boolean, tmdbActive: Boolean,
                                   policy: TmdbEnrichmentPolicy, url: String?): Boolean =
    configReady && ArtworkPolicy.url(url) != null &&
        (!tmdbActive || policy.mode(TmdbField.POSTER) != TmdbFieldMode.PREFER)

/** A release on a newly focused poster is not a new directional press.
 * Native downTime and original VodKey bind an intercepted edge gesture to
 * its initial key-down; autorepeat cannot arm an edge after moving there.
 */
internal class VodDirectionPress {
    private data class Press(val origin: VodKey, val code: Int, val downTime: Long)
    private var armed: Press? = null

    fun down(origin: VodKey, code: Int, downTime: Long, repeat: Int, intercept: Boolean) {
        if (repeat == 0) armed = if (intercept) Press(origin, code, downTime) else null
    }

    fun up(origin: VodKey, code: Int, downTime: Long, canceled: Boolean): Boolean {
        val press = armed ?: return false
        if (press.code != code) return false
        armed = null
        return !canceled && press.origin == origin && press.downTime == downTime
    }
}

internal data class VodSeriesActionLayout(val top: Float, val episodeWidth: Float)

/** Keep actions and seasons at the same origin. Fit the episode strip in the
 * remaining height, rather than scrolling the whole action panel with focus.
 * 44dp season row + 8dp gap + 8dp bottom + 42dp episode chrome/padding.
 */
internal fun vodSeriesActionLayout(height: Float): VodSeriesActionLayout {
    val available = height.coerceAtLeast(0f)
    val top = (available - 180f).coerceIn(0f, 56f)
    val pictureHeight = (available - top - 102f).coerceAtLeast(0f)
    val width = (pictureHeight * 16f / 9f + 10f).coerceIn(10f, 150f)
    return VodSeriesActionLayout(top, width)
}

/** Width drives the 2:3 poster, not the height of the screen. The unused
 * height belongs to the preview. On short screens reserve room for metadata
 * and let the image fit without cropping. All measurements are in dp.
 */
internal fun vodPosterRowHeight(width: Float, height: Float, gap: Float): Float {
    val available = height.coerceAtLeast(0f)
    val cardWidth = ((width - 8f - gap * (VOD_POSTER_COLUMNS - 1)) / VOD_POSTER_COLUMNS)
        .coerceAtLeast(0f)
    // 5 dp card padding on each side, 4 dp gap and 20 dp caption.
    val ideal = (cardWidth - 10f).coerceAtLeast(0f) * 1.5f + 34f
    val metadataReserve = minOf(210f, available * 0.48f)
    return ideal.coerceAtMost(available - metadataReserve)
}

/** Show at most 28 dp of the next row, only when metadata has room.
 * The inter-row gap is additional and also reserved at the end of the list. */
internal fun vodNextRowPeekHeight(height: Float, rowHeight: Float, gap: Float): Float {
    val available = height.coerceAtLeast(0f)
    val metadataReserve = minOf(210f, available * 0.48f)
    val peek = (available - rowHeight - metadataReserve - gap).coerceIn(0f, 28f)
    return if (peek >= 8f) peek else 0f
}

internal fun vodRightWrap(index: Int, count: Int, hasMore: Boolean): Int? =
    (index + 1).takeIf { index >= 0 && index < count &&
        index % VOD_POSTER_COLUMNS == VOD_POSTER_COLUMNS - 1 && (it < count || hasMore) }

/** Preserve the column when possible, clamping on an incomplete final row.
 * If another page exists, wait for the first item of the new row rather than
 * relying on Compose to focus a partially visible neighbour. */
internal fun vodVerticalTarget(index: Int, count: Int, down: Boolean, hasMore: Boolean): Int? {
    if (index !in 0 until count) return null
    if (!down) return (index - VOD_POSTER_COLUMNS).takeIf { it >= 0 }
    val start = vodRowStart(index) + VOD_POSTER_COLUMNS
    if (start >= count) return start.takeIf { hasMore }
    return (index + VOD_POSTER_COLUMNS).coerceAtMost(count - 1)
}

internal fun vodNextRowItems(rows: List<VodItem>, rowStart: Int): List<VodItem> {
    if (rowStart < 0 || rowStart >= rows.size) return emptyList()
    val start = (vodRowStart(rowStart) + VOD_POSTER_COLUMNS).coerceAtMost(rows.size)
    return rows.subList(start, (start + VOD_POSTER_COLUMNS).coerceAtMost(rows.size))
}

internal fun vodRowStart(index: Int): Int =
    if (index < 0) -1 else index / VOD_POSTER_COLUMNS * VOD_POSTER_COLUMNS

private val gridArtworkFields = setOf(TmdbField.TITLE, TmdbField.POSTER)
private val gridRatingFields = gridArtworkFields + TmdbField.RATING

/** Only fields rendered on every card justify eager metadata work. */
internal fun vodGridFields(showRating: Boolean): Set<TmdbField> =
    if (showRating) gridRatingFields else gridArtworkFields

internal fun needsVodGridDetails(item: VodItem, tmdb: TmdbEnrichmentPolicy?, showRating: Boolean,
                                 unavailable: Set<TmdbField> = emptySet()): Boolean =
    ArtworkPolicy.url(item.providerMetadata.poster) == null ||
        (showRating && item.providerMetadata.rating?.let { it.isFinite() && it in 0.0..10.0 } != true) ||
        tmdb?.needsLookup(item, vodGridFields(showRating), unavailable) == true

/** Full preview data is necessary only after stable focus, not for each poster. */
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
                                  focused: VodKey?, showPeek: Boolean = false): List<VodItem> {
    val window = visible.mapNotNull { (index, key) ->
        rows.getOrNull(index)?.takeIf { vodGridKey(it.key) == key }
    }.distinctBy { it.key }
    val first = window.firstOrNull { it.key == focused }
    val prioritized = if (first == null) window else listOf(first) + window.filterNot { it.key == first.key }
    val index = if (focused == null) visible.firstOrNull()?.first ?: -1 else rows.indexOfFirst { it.key == focused }
    val next = if (showPeek) vodNextRowItems(rows, index) else emptyList()
    return (prioritized + next).distinctBy { it.key }.take(32)
}


/** Bounded lookahead independent of lazy-grid composition. First the focus,
 * then its likely destinations, then the rest of the current/adjacent rows.
 * Never request items outside the already loaded provider page(s).
 */
internal fun vodPreparationIndices(count: Int, focused: Int): List<Int> {
    if (focused !in 0 until count) return emptyList()
    val start = vodRowStart(focused)
    val end = minOf(count, start + VOD_POSTER_COLUMNS)
    val next = start + VOD_POSTER_COLUMNS
    val previous = start - VOD_POSTER_COLUMNS
    return buildList {
        add(focused)
        if (focused + 1 < count) add(focused + 1)
        if (focused > start) add(focused - 1)
        vodVerticalTarget(focused, count, true, false)?.let { add(it) }
        vodVerticalTarget(focused, count, false, false)?.let { add(it) }
        addAll(start until end)
        addAll(next until minOf(count, next + VOD_POSTER_COLUMNS))
        if (previous >= 0) addAll(previous until start)
    }.distinct().take(VOD_POSTER_COLUMNS * 3)
}

/** Current-row items without a usable poster decision come before optional
 * metadata for cards that already have a provider image. Adjacent rows last. */
internal fun vodMetadataOrder(count: Int, focused: Int, needsPoster: (Int) -> Boolean): List<Int> {
    val window = vodPreparationIndices(count, focused)
    val visible = vodInitialRowIndices(count, focused).toSet()
    val (current, adjacent) = window.partition { it in visible }
    val (missing, ready) = current.partition(needsPoster)
    return missing + ready + adjacent
}

/** At most the same-column item in each neighboring already loaded row. */
internal fun vodAdjacentPosterIndices(count: Int, focused: Int): List<Int> =
    if (focused !in 0 until count) emptyList() else listOfNotNull(
        vodVerticalTarget(focused, count, true, false), vodVerticalTarget(focused, count, false, false))

/** The current focusable row, independent of lazy-grid composition. */
internal fun vodInitialRowIndices(count: Int, focused: Int): List<Int> {
    if (focused !in 0 until count) return emptyList()
    val start = vodRowStart(focused)
    return (start until minOf(count, start + VOD_POSTER_COLUMNS)).toList()
}
