package app.lunatv.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One source/revision, remote provider order. No persistent catalog or stream URLs. */
class StalkerMovieRepository(
    override val sourceId: String,
    private val revision: String,
    private val session: suspend () -> StalkerApi,
    private val validate: suspend () -> Unit = {},
    private val titleHint: String? = null,
    // Explicit verified capabilities; the production factory defaults to false.
    override val supportsSearch: Boolean = false,
    private val verifiedTitleOrder: Boolean = false
) : PlayableVodRepository {
    override val supportedOrders: Set<VodOrder> = if (verifiedTitleOrder)
        setOf(VodOrder.SOURCE, VodOrder.TITLE_ASC) else setOf(VodOrder.SOURCE)
    private fun movie(kind: MediaKind) {
        if (kind != MediaKind.MOVIE) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }
    private fun key(key: VodKey) {
        movie(key.kind)
        require(key.sourceId == sourceId)
    }
    private suspend fun <T> request(block: suspend (StalkerApi) -> T): T {
        val value = block(session())
        currentCoroutineContext().ensureActive()
        validate()
        return value
    }
    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        movie(kind)
        return request { it.movieCategories() }
    }

    override suspend fun categorySummary(kind: MediaKind): VodCategorySummary {
        movie(kind)
        return request { api ->
            VodCategorySummary(api.movieCategories(),
                mapOf("vod" to api.vodEndpointCount(StalkerApi.SeriesNamespace.LEGACY)))
        }
    }

    /** Count raw portal rows, not just movies. Skip legacy-only pages internally.
     * Unknown movie-only total stays unknown. */
    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery,
                                   cursor: PageCursor?): VodPage {
        movie(kind)
        if (query.year != null || query.order !in supportedOrders ||
            (query.text.isNotBlank() && !supportsSearch)) throw ProviderException(ProviderFailure.UNSUPPORTED)
        val scope = PlaylistIdentity.digest("stalker.movie.cursor.v2", sourceId, revision,
            categoryId.orEmpty(), query.text, query.order.name)
        val parts = cursor?.opaque?.split(':', limit = 7)
        if (parts != null) require(parts.size == 7 && parts[0] == scope)
        var page = parts?.get(1)?.toIntOrNull() ?: if (parts == null) 1 else error("Invalid cursor")
        var consumed = parts?.get(2)?.toLongOrNull() ?: if (parts == null) 0L else error("Invalid cursor")
        var total = parts?.get(3)?.takeIf { it != "-" }?.let { it.toLongOrNull() ?: error("Invalid total") }
        var stride = parts?.get(4)?.takeIf { it != "-" }?.let { it.toIntOrNull() ?: error("Invalid size") }
        val previous = parts?.get(5)?.takeIf { it.isNotEmpty() }
        var lastTitle = parts?.get(6)?.takeIf { it.isNotEmpty() }?.let {
            java.net.URLDecoder.decode(it, "UTF-8")
        }
        require(lastTitle?.let { it.length <= 512 } != false)
        require(page in 1..12_000 && consumed in 0L..1_000_000L &&
            total?.let { it in consumed..1_000_000L } != false &&
            stride?.let { it in 1..1_000 } != false)
        return request { api ->
            val seen = HashSet<String>()
            previous?.let { seen.add(it) }
            repeat(32) {
                currentCoroutineContext().ensureActive()
                val result = api.moviePage(categoryId, page, query)
                if (query != VodQuery() && (result.total == null || result.pageSize == null))
                    throw ProviderException(ProviderFailure.UNSUPPORTED)
                if (query.order == VodOrder.TITLE_ASC) {
                    for (row in result.movies) {
                        val title = CatalogQueryPolicy.normalize(row.title)
                        if (lastTitle?.let { title < it } == true)
                            throw ProviderException(ProviderFailure.UNSUPPORTED)
                        lastTitle = title
                    }
                }
                if (result.total != null && total != null && result.total != total ||
                    result.pageSize != null && stride != null && result.pageSize != stride)
                    throw ProviderException(ProviderFailure.INCOMPLETE)
                if (total == null) total = result.total
                if (stride == null) stride = result.pageSize
                val count = result.rawCount
                if (count > (stride ?: 1_000) ||
                    consumed + count > 1_000_000L ||
                    total?.let { consumed + count > it } == true)
                    throw ProviderException(ProviderFailure.INCOMPLETE)
                if (count == 0) {
                    if (total?.let { consumed != it } == true) throw ProviderException(ProviderFailure.INCOMPLETE)
                    return@request VodPage(emptyList())
                }
                if (!seen.add(result.fingerprint)) throw ProviderException(ProviderFailure.INCOMPLETE)
                consumed += count
                val done = total?.let { consumed == it } == true
                if (!done && total != null && stride?.let { count != it } == true)
                    throw ProviderException(ProviderFailure.INCOMPLETE)
                if (!done && page >= 12_000) throw ProviderException(ProviderFailure.INCOMPLETE)
                val next = if (done) null else PageCursor(
                    "$scope:${page + 1}:$consumed:${total ?: "-"}:${stride ?: "-"}:${result.fingerprint}:" +
                        lastTitle?.let { java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty())
                val rows = result.movies.map { it.item(sourceId) }
                if (rows.isNotEmpty() || done)
                    return@request VodPagePolicy.catalog(sourceId, kind, VodPage(rows, next))
                page++
            }
            throw ProviderException(ProviderFailure.INCOMPLETE)
        }
    }

    override suspend fun details(key: VodKey): VodItem {
        key(key)
        return request { it.movie(key.mediaId, titleHint).item(sourceId) }
    }
    override suspend fun resolve(key: VodKey): PlayableStream {
        key(key)
        return request { it.movieStream(it.movie(key.mediaId, titleHint)) }
    }
    override suspend fun seasons(series: VodKey): List<VodSeason> =
        throw ProviderException(ProviderFailure.UNSUPPORTED)
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage =
        throw ProviderException(ProviderFailure.UNSUPPORTED)
}
