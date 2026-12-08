package app.lunatv.player.ui.vod

import android.content.Context
import android.content.pm.ApplicationInfo
import app.lunatv.core.*
import app.lunatv.player.R

/** Explicit opt-in UI fixture. No network, locator, playback or persistence. */
internal class DemoVodRepository(private val context: Context) : VodCatalogRepository {
    init { check(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) }
    override val sourceId = "debug-preview"
    override val supportsTmdb = false
    override val supportedOrders = VodOrder.entries.toSet()
    override val supportsSearch = true
    override val supportsYearFilter = true

    override suspend fun categories(kind: MediaKind): List<VodCategory> =
        (1..3).map { VodCategory(it.toString(), context.getString(R.string.ui_demo_category, it)) }

    private fun catalog(kind: MediaKind): List<VodItem> {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        return (1..36).map { n ->
            VodItem(VodKey(sourceId, kind, n.toString()),
                context.getString(if (kind == MediaKind.SERIES) R.string.ui_demo_series else R.string.ui_demo_movie, n),
                providerMetadata = VodMetadata(overview = context.getString(R.string.ui_demo_description),
                    year = 2020 + n % 6, rating = (50 + n % 45) / 10.0),
                categoryId = ((n - 1) % 3 + 1).toString())
        }
    }

    private fun pageOf(items: List<VodItem>, cursor: PageCursor?, size: Int): VodPage {
        val offset = cursor?.opaque?.toIntOrNull() ?: if (cursor == null) 0 else error("Invalid cursor")
        require(offset in 0..items.size)
        val end = minOf(items.size, offset + size)
        return VodPage(items.subList(offset, end), if (end < items.size) PageCursor(end.toString()) else null,
            items.size.toLong())
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        pageOf(catalog(kind).filter { categoryId == null || it.categoryId == categoryId }, cursor, 12)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage =
        pageOf(CatalogQueryPolicy.vod(catalog(kind).filter { categoryId == null || it.categoryId == categoryId }, query), cursor, 12)

    override suspend fun details(key: VodKey): VodItem {
        require(key.sourceId == sourceId)
        return catalog(key.kind).first { it.key == key }
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> {
        require(series.kind == MediaKind.SERIES)
        details(series)
        return listOf(VodSeason(1), VodSeason(2))
    }

    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
        require(seasons(series).any { it.number == season })
        val rows = (1..8).map { n ->
            VodItem(VodKey(sourceId, MediaKind.EPISODE, "${series.mediaId}:$season:$n"),
                context.getString(R.string.ui_episode, season, n), parentSeriesId = series.mediaId,
                season = season, episode = n)
        }
        return pageOf(rows, cursor, 4)
    }
}
