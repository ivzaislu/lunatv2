package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface XtreamPlayableRepository : PlayableVodRepository

internal class XtreamSeriesRepository(
    private val source: MovieSource,
    private val sources: SourceRepository
) : XtreamPlayableRepository {
    override val sourceId = source.id
    override val supportedOrders = VodOrder.entries.toSet()
    override val supportsSearch = true
    override val supportsYearFilter = true
    private val detailMutex = Mutex()
    private class CachedInfo(val id: String, val info: XtreamApi.SeriesInfo, val at: Long) {
        val seasons by lazy { info.episodes.map { it.season }.distinct().sorted().map { VodSeason(it) } }
        data class SeasonPage(val season: Int, val rows: List<VodItem>, val scope: String)
        private var page: SeasonPage? = null
        @Synchronized fun seasonPage(source: MovieSource, season: Int): SeasonPage {
            page?.takeIf { it.season == season }?.let { return it }
            val rows = info.episodes.asSequence().filter { it.season == season }.map { it.item(source.id) }.toList()
            val scope = PlaylistIdentity.digestParts(
                sequenceOf("xc.episodes.page.v1", source.id, source.revision, id, season.toString()) +
                    rows.asSequence().map { it.key.mediaId })
            return SeasonPage(season, rows, scope).also {
                // A very large season can still be browsed but is not retained
                // as a second large projection of the provider's raw episode list.
                page = it.takeIf { rows.size <= 1200 && rows.sumOf(VodMemoryWeight::item) <= 1_000_000L }
            }
        }
    }
    private var currentInfo: CachedInfo? = null

    private suspend fun <T> request(block: suspend (XtreamApi) -> T): T {
        val api = sources.xtreamVodSession(source, MediaKind.SERIES)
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
    private suspend fun info(id: String) = detailMutex.withLock {
        sources.checkSeriesSource(source)
        val now = System.nanoTime()
        currentInfo?.takeIf { it.id == id && now - it.at in 0L until 600_000_000_000L }
            ?: CachedInfo(id, request { it.seriesInfo(id) }, System.nanoTime()).also { currentInfo = it }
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
        return sources.xtreamVodSnapshots.page(
            XtreamVodSnapshotCache.Key(sourceId, source.revision, kind, categoryId), query, cursor,
            validate = { sources.checkSeriesSource(source) },
            load = { request { api -> api.series(categoryId).map { it.item(sourceId) } } })
    }

    override suspend fun details(key: VodKey): VodItem {
        if (key.kind == MediaKind.SERIES) {
            requireSeries(key)
            val detail = info(key.mediaId).info.series.item(sourceId)
            val listed = sources.xtreamVodSnapshots.listed(key, source.revision)
            return detail.withCatalogIds(listed)
        }
        val (seriesId, episodeId) = episodeIds(key)
        return info(seriesId).info.episodes.firstOrNull { it.id == episodeId }?.item(sourceId)
            ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> {
        requireSeries(series)
        return info(series.mediaId).seasons
    }

    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
        requireSeries(series)
        val page = info(series.mediaId).seasonPage(source, season)
        return pageOf(page.rows, page.scope, cursor)
    }

    override suspend fun resolve(key: VodKey): PlayableStream {
        val (seriesId, episodeId) = episodeIds(key)
        // A browse snapshot is descriptive, not proof of current availability.
        // Re-read the exact episode at each resolve, including retries/history.
        val latest = detailMutex.withLock {
            request { it.seriesInfo(seriesId) }.also {
                currentInfo = CachedInfo(seriesId, it, System.nanoTime())
            }
        }
        val episode = latest.episodes.firstOrNull { it.id == episodeId }
            ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
        return request { api -> api.episodeStream(episode) }
    }
}
