package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface XtreamPlayableRepository : VodCatalogRepository {
    suspend fun resolve(key: VodKey): PlayableStream
}

internal class XtreamSeriesRepository(
    private val source: MovieSource,
    private val sources: SourceRepository
) : XtreamPlayableRepository {
    override val sourceId = source.id
    override val supportedOrders = VodOrder.entries.toSet()
    override val supportsSearch = true
    override val supportsYearFilter = true
    private val catalogMutex = Mutex()
    private val detailMutex = Mutex()
    private var snapshot: List<VodItem>? = null
    private val pageCache = VodQueryCache()
    private var currentInfo: Pair<String, XtreamApi.SeriesInfo>? = null

    private suspend fun <T> request(block: suspend (XtreamApi) -> T): T {
        val api = XtreamApi(sources.openSeriesSource(source))
        val value = block(api)
        sources.checkSeriesSource(source)
        return value
    }

    private fun series(kind: MediaKind) {
        if (kind != MediaKind.SERIES) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }
    private fun requireSeries(key: VodKey) {
        series(key.kind)
        require(key.sourceId == sourceId)
    }
    private fun episodeIds(key: VodKey): Pair<String, String> {
        require(key.sourceId == sourceId && key.kind == MediaKind.EPISODE)
        val match = Regex("([0-9]{1,32}):([0-9]{1,32})").matchEntire(key.mediaId)
            ?: throw ProviderException(ProviderFailure.INVALID_RESPONSE)
        return match.groupValues[1] to match.groupValues[2]
    }

    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        series(kind)
        return request { api -> api.categories(kind).map { VodCategory(it.id, it.name, it.parentId) } }
    }
    private suspend fun rows() = catalogMutex.withLock {
        sources.checkSeriesSource(source)
        snapshot ?: request { api -> api.series().map { it.item(sourceId) } }.also { snapshot = it }
    }

    private suspend fun info(id: String) = detailMutex.withLock {
        sources.checkSeriesSource(source)
        currentInfo?.takeIf { it.first == id }?.second ?: request { it.seriesInfo(id) }
            .also { currentInfo = id to it }
    }

    private suspend fun pageOf(rows: List<VodItem>, scope: String, cursor: PageCursor?): VodPage {
        val offset = if (cursor == null) 0 else {
            require(cursor.opaque.substringBefore(':') == scope)
            cursor.opaque.substringAfter(':').toIntOrNull() ?: error("Invalid cursor")
        }
        require(offset in 0..rows.size)
        val end = minOf(rows.size, offset + 50)
        sources.checkSeriesSource(source)
        return VodPage(rows.subList(offset, end).toList(),
            if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong())
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        series(kind)
        val rows = pageCache.rows(rows(), categoryId, query)
        val scope = PlaylistIdentity.digest("xc.series.page.v1", sourceId, source.revision,
            categoryId.orEmpty(), query.text, query.order.name, query.year?.toString().orEmpty())
        return pageOf(rows, scope, cursor)
    }

    override suspend fun details(key: VodKey): VodItem {
        if (key.kind == MediaKind.SERIES) {
            requireSeries(key)
            val detail = info(key.mediaId).series.item(sourceId)
            val listed = catalogMutex.withLock { snapshot?.firstOrNull { it.key == key } }
            return detail.withCatalogIds(listed)
        }
        val (seriesId, episodeId) = episodeIds(key)
        return info(seriesId).episodes.firstOrNull { it.id == episodeId }?.item(sourceId)
            ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> {
        requireSeries(series)
        return info(series.mediaId).episodes.map { it.season }.distinct().sorted().map { VodSeason(it) }
    }

    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
        requireSeries(series)
        val rows = info(series.mediaId).episodes.filter { it.season == season }.map { it.item(sourceId) }
        val scope = PlaylistIdentity.digest("xc.episodes.page.v1", sourceId, source.revision,
            series.mediaId, season.toString(), *rows.map { it.key.mediaId }.toTypedArray())
        return pageOf(rows, scope, cursor)
    }

    override suspend fun resolve(key: VodKey): PlayableStream {
        val (seriesId, episodeId) = episodeIds(key)
        return request { api ->
            val episode = api.seriesInfo(seriesId).episodes.firstOrNull { it.id == episodeId }
                ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
            api.episodeStream(episode)
        }
    }
}
