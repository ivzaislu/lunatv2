package app.lunatv.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Lazy, source-scoped playback queue for ONE season, in provider order.
 * Never consult TMDB for playable episodes or advance to another season.
 */
class SeriesEpisodeQueue(private val repository: VodCatalogRepository) {
    suspend fun next(after: VodItem): VodItem? {
        require(after.key.kind == MediaKind.EPISODE && after.key.sourceId in repository.sourceIds)
        val series = VodKey(after.key.sourceId, MediaKind.SERIES, requireNotNull(after.parentSeriesId))
        val season = requireNotNull(after.season)
        var found = false
        var variant: Int? = null
        var cursor: PageCursor? = null
        val visited = hashSetOf<String>()
        val keys = hashSetOf<VodKey>()
        do {
            currentCoroutineContext().ensureActive()
            require(visited.size < 10_000)
            val page = VodPagePolicy.episodes(series, season, repository.episodes(series, season, cursor))
            require(page.items.size <= 1000)
            for (item in page.items) {
                if (!keys.add(item.key)) continue
                if (found && (variant == null ||
                        item.episodeVariant == variant && item.episode != after.episode)) return item
                if (item.key == after.key) {
                    found = true
                    variant = item.episodeVariant
                }
            }
            cursor = page.next
            if (cursor != null) require(page.items.isNotEmpty() && visited.add(cursor.opaque))
        } while (cursor != null)
        require(found)
        return null
    }
}
