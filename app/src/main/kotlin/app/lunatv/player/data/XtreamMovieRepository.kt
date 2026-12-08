package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One bounded, source revision-scoped catalogue. Fetch the complete provider list once
 * before local filtering and pagination. Never substitute demo results on error. */
internal class XtreamMovieRepository(
    private val source: MovieSource,
    private val sources: SourceRepository
) : XtreamPlayableRepository {
    override val sourceId = source.id
    override val supportedOrders = VodOrder.entries.toSet()
    override val supportsSearch = true
    override val supportsYearFilter = true
    private val mutex = Mutex()
    private var snapshot: List<VodItem>? = null
    private val pageCache = VodQueryCache()

    private suspend fun <T> request(block: suspend (XtreamApi) -> T): T {
        val api = XtreamApi(sources.openMovieSource(source))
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

    private suspend fun rows(): List<VodItem> = mutex.withLock {
        sources.checkMovieSource(source)
        snapshot ?: request { api -> api.movies().map { it.item(sourceId) } }.also { snapshot = it }
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        movie(kind)
        val rows = pageCache.rows(rows(), categoryId, query)
        val scope = PlaylistIdentity.digest("xc.vod.page.v1", sourceId, source.revision,
            categoryId.orEmpty(), query.text, query.order.name, query.year?.toString().orEmpty())
        val offset = if (cursor == null) 0 else {
            require(cursor.opaque.substringBefore(':') == scope)
            cursor.opaque.substringAfter(':').toIntOrNull() ?: error("Invalid cursor")
        }
        require(offset in 0..rows.size)
        val end = minOf(rows.size, offset + 50)
        sources.checkMovieSource(source)
        return VodPage(rows.subList(offset, end).toList(),
            if (end < rows.size) PageCursor("$scope:$end") else null, rows.size.toLong())
    }

    override suspend fun details(key: VodKey): VodItem {
        key(key)
        val detail = request { it.movieInfo(key.mediaId).item(sourceId) }
        val listed = mutex.withLock { snapshot?.firstOrNull { it.key == key } }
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
