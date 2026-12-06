package app.lunatv.core

/** A source-scoped catalog. Consumers must not infer availability from metadata. */
data class VodCategory(val id: String, val title: String, val parentId: String? = null)
data class VodPage(val items: List<VodItem>, val next: PageCursor? = null, val total: Long? = null)
data class VodSeason(val number: Int, val title: String? = null)

interface VodCatalogRepository {
    val sourceId: String
    suspend fun categories(kind: MediaKind): List<VodCategory>
    suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage
    suspend fun details(key: VodKey): VodItem
    suspend fun seasons(series: VodKey): List<VodSeason>
    suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage
}

/** Rendering boundary: reject wrong source/kind, duplicate keys and episodes from another series.
 * An adapter must give multiple playable variants distinct stable keys when they are separate items.
 */
object VodPagePolicy {
    fun catalog(sourceId: String, kind: MediaKind, page: VodPage): VodPage {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        require(page.items.all { it.key.sourceId == sourceId && it.key.kind == kind })
        require(page.items.map { it.key }.distinct().size == page.items.size)
        return page
    }

    fun episodes(series: VodKey, season: Int, page: VodPage): VodPage {
        require(series.kind == MediaKind.SERIES)
        require(page.items.all { it.key.sourceId == series.sourceId && it.key.kind == MediaKind.EPISODE &&
            it.parentSeriesId == series.mediaId && it.season == season })
        require(page.items.map { it.key }.distinct().size == page.items.size)
        return page
    }

    fun details(key: VodKey, item: VodItem): VodItem {
        require(key == item.key)
        return item
    }
}
