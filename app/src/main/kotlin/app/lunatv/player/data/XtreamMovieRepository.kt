package app.lunatv.player.data

import app.lunatv.core.*
/** Category-scoped array response, shared bounded snapshot, local UI pages. */
internal class XtreamMovieRepository(
    private val source: MovieSource,
    private val sources: SourceRepository
) : XtreamPlayableRepository {
    override val sourceId = source.id
    override val supportedOrders = VodOrder.entries.toSet()
    override val supportsSearch = true
    override val supportsYearFilter = true

    private suspend fun <T> request(block: suspend (XtreamApi) -> T): T {
        val api = sources.xtreamVodSession(source, MediaKind.MOVIE)
        val value = block(api)
        sources.checkMovieSource(source)
        return value
    }

    private fun movie(kind: MediaKind) {
        if (kind != MediaKind.MOVIE) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }
    private fun key(key: VodKey) {
        movie(key.kind)
        require(key.sourceId == sourceId)
    }

    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        movie(kind)
        return request { api -> api.categories(kind).map { VodCategory(it.id, it.name, it.parentId) } }
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        movie(kind)
        return sources.xtreamVodSnapshots.page(
            XtreamVodSnapshotCache.Key(sourceId, source.revision, kind, categoryId), query, cursor,
            validate = { sources.checkMovieSource(source) },
            load = { request { api -> api.movies(categoryId).map { it.item(sourceId) } } })
    }

    override suspend fun details(key: VodKey): VodItem {
        key(key)
        val detail = request { it.movieInfo(key.mediaId).item(sourceId) }
        val listed = sources.xtreamVodSnapshots.listed(key, source.revision)
        return detail.withCatalogIds(listed)
    }

    override suspend fun resolve(key: VodKey): PlayableStream {
        key(key)
        return request { it.movieStream(it.movieInfo(key.mediaId)) }
    }

    override suspend fun seasons(series: VodKey): List<VodSeason> = throw ProviderException(ProviderFailure.UNSUPPORTED)
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage =
        throw ProviderException(ProviderFailure.UNSUPPORTED)
}
