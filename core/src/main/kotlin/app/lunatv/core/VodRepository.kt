package app.lunatv.core

/** A source-scoped catalog. Consumers must not infer availability from metadata. */
data class VodCategory(val id: String, val title: String, val parentId: String? = null,
                       val reportedCount: Long? = null) {
    init { require(reportedCount == null || reportedCount >= 0) }
}

/** Small provider summary, never a catalogue scan. Endpoint counts describe
 * raw rows, not necessarily unique films or series. Null means unknown.
 * An absent endpoint key means it was not enabled/supported. */
data class VodCategorySummary(val categories: List<VodCategory>,
                              val endpointCounts: Map<String, Long?> = emptyMap()) {
    init {
        require(categories.size <= 4_000 && categories.map { it.id }.distinct().size == categories.size)
        require(endpointCounts.size <= 8 && endpointCounts.values.all { it == null || it >= 0 })
    }
}
data class VodPage(val items: List<VodItem>, val next: PageCursor? = null, val total: Long? = null)
data class VodSeason(val number: Int, val title: String? = null, val providerMetadata: VodMetadata = VodMetadata(),
                     val partialList: Boolean = false)

interface VodCatalogRepository {
    val sourceId: String
    val sourceIds: Set<String> get() = setOf(sourceId)
    val supportsTmdb: Boolean get() = true
    /** Metadata capability belongs to the actual provider, including combined catalogs. */
    fun supportsTmdb(key: VodKey): Boolean = key.sourceId in sourceIds && supportsTmdb
    val supportedOrders: Set<VodOrder> get() = setOf(VodOrder.SOURCE)
    val supportsSearch: Boolean get() = false
    /** One provider catalogue may contain both playable movies and series. */
    val mixedCatalog: Boolean get() = false
    suspend fun openCatalogItem(item: VodItem): VodItem = item
    val searchRequiresAll: Boolean get() = false
    /** Some providers expose several source rows for one logical catalogue card. */
    val allowDuplicateCatalogPages: Boolean get() = false
    /** Some providers must traverse a selected series to discover season headers. */
    val deferSeasonDiscovery: Boolean get() = false
    fun deferSeasonDiscovery(key: VodKey): Boolean = deferSeasonDiscovery
    val supportsYearFilter: Boolean get() = false
    suspend fun categories(kind: MediaKind): List<VodCategory>
    /** Default providers expose categories without a reliable cheap count. */
    suspend fun categorySummary(kind: MediaKind): VodCategorySummary = VodCategorySummary(categories(kind))
    suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage
    /** Query applies to the whole selected catalog BEFORE pagination. Unsupported queries must fail. */
    suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        if (query != VodQuery()) throw ProviderException(ProviderFailure.UNSUPPORTED)
        return page(kind, categoryId, cursor)
    }
    suspend fun details(key: VodKey): VodItem
    suspend fun details(item: VodItem): VodItem = details(item.key)
    suspend fun seasons(series: VodKey): List<VodSeason>
    suspend fun seasons(series: VodItem): List<VodSeason> = seasons(series.key)
    suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage
}

/** Common playback contract for all real VOD providers. */
interface PlayableVodRepository : VodCatalogRepository {
    suspend fun resolve(key: VodKey): PlayableStream
    suspend fun resolve(item: VodItem): PlayableStream = resolve(item.key)
}

/** Rendering boundary: reject wrong source/kind, duplicate keys and episodes from another series.
 * An adapter must give multiple playable variants distinct stable keys when they are separate items.
 */
object VodPagePolicy {
    fun catalog(sourceId: String, kind: MediaKind, page: VodPage, mixed: Boolean = false): VodPage =
        catalog(setOf(sourceId), kind, page, mixed)

    fun catalog(sourceIds: Set<String>, kind: MediaKind, page: VodPage, mixed: Boolean = false): VodPage {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        val allowed = if (mixed) setOf(MediaKind.MOVIE, MediaKind.SERIES) else setOf(kind)
        require(page.items.all { it.key.sourceId in sourceIds && it.key.kind in allowed })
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
