package app.lunatv.core

/** Identity and availability belong to the source, never to TMDB. */
data class VodKey(val sourceId: String, val kind: MediaKind, val mediaId: String) {
    init {
        require(sourceId.isNotBlank() && mediaId.isNotBlank())
        require(kind in setOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.EPISODE))
    }
    override fun toString() = "VodKey(redacted)"
}

enum class MetadataKind { MOVIE, TV }
data class ExternalMediaIds(val kind: MetadataKind, val tmdbId: Long? = null, val imdbId: String? = null) {
    init { require(tmdbId == null || tmdbId > 0) }
}

/** Descriptive data only. No stream URL, credentials or availability flags. */
data class VodMetadata(
    val title: String? = null,
    val originalTitle: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val runtimeMinutes: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val genres: List<String> = emptyList(),
    val rating: Double? = null,
    val cast: List<String> = emptyList(),
    val externalIds: ExternalMediaIds? = null,
) {
    override fun toString() = "VodMetadata(redacted)"
}

data class VodItem(
    val key: VodKey,
    val providerTitle: String,
    val providerMetadata: VodMetadata = VodMetadata(),
    val enrichment: VodMetadata? = null,
    val categoryId: String? = null,
    val parentSeriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
) {
    val title get() = enrichment?.title?.takeIf(String::isNotBlank)
        ?: providerMetadata.title?.takeIf(String::isNotBlank) ?: providerTitle
    val overview get() = enrichment?.overview?.takeIf(String::isNotBlank) ?: providerMetadata.overview
    val poster get() = enrichment?.poster?.takeIf(String::isNotBlank) ?: providerMetadata.poster
    val backdrop get() = enrichment?.backdrop?.takeIf(String::isNotBlank) ?: providerMetadata.backdrop
    val year get() = enrichment?.year ?: providerMetadata.year
    val rating get() = enrichment?.rating ?: providerMetadata.rating
    override fun toString() = "VodItem(redacted)"
}

/** Keep the list response's explicit IDs if the detail endpoint omits them.
 * Never combine IDs from conflicting records or a different provider item. */
fun VodItem.withCatalogIds(catalog: VodItem?): VodItem {
    if (catalog == null || catalog.key != key) return this
    val ids = providerMetadata.externalIds ?: catalog.providerMetadata.externalIds
    val year = providerMetadata.year ?: catalog.providerMetadata.year
    return copy(providerMetadata = providerMetadata.copy(externalIds = ids, year = year))
}

/** Future adapter: enrichment is optional; a null match must not hide a provider item.
 * Implementations must not use a provider's credentials when contacting metadata services.
 * Locale is a BCP-47 tag. Cancellation must propagate.
 */
interface VodMetadataRepository {
    suspend fun find(item: VodItem, locale: String): VodMetadata?
}

/** Episodes must be supplied by the provider. Metadata cannot create playable episodes. */
fun availableEpisodes(series: VodKey, episodes: List<VodItem>, season: Int?): List<VodItem> =
    episodes.filter { series.kind == MediaKind.SERIES && it.key.sourceId == series.sourceId &&
        it.key.kind == MediaKind.EPISODE && it.parentSeriesId == series.mediaId &&
        (season == null || it.season == season) }
