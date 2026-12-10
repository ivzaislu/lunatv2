package app.lunatv.core

import com.google.gson.JsonParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One catalogue for the owner's VPortal protocol. The MOVIE browse slot is
 * only a navigation/cache namespace; actual playback identities retain kind. */
class VPortalCatalogRepository(
    override val sourceId: String,
    revision: String,
    private val session: suspend () -> VPortalApi,
    private val validate: suspend () -> Unit = {}
) : PlayableVodRepository {
    private val browse = VPortalMovieRepository(sourceId, revision, session, validate, mixed = true)
    private val movies = VPortalMovieRepository(sourceId, revision, session, validate)
    private val series = VPortalSeriesRepository(sourceId, revision, session, validate)
    override val mixedCatalog = true
    override val supportsSearch = true
    override val searchRequiresAll = true
    override val allowDuplicateCatalogPages = true
    override val deferSeasonDiscovery = true

    override suspend fun categories(kind: MediaKind) = browse.categories(kind)
    override suspend fun categorySummary(kind: MediaKind) = browse.categorySummary(kind)
    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) =
        browse.page(kind, categoryId, cursor)
    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?) =
        browse.queryPage(kind, categoryId, query, cursor)

    private fun provider(key: VodKey): PlayableVodRepository {
        require(key.sourceId == sourceId)
        return when (key.kind) {
            MediaKind.MOVIE -> movies
            MediaKind.SERIES, MediaKind.EPISODE -> series
            else -> throw ProviderException(ProviderFailure.UNSUPPORTED)
        }
    }

    override suspend fun openCatalogItem(item: VodItem): VodItem {
        require(item.key.sourceId == sourceId)
        validate()
        if (!item.needsKindResolution) return item
        val api = session()
        val locator = try {
            JsonParser.parseString(item.providerRoute ?: invalid()).asJsonObject
        } catch (_: Exception) { invalid() }
        val route = locator.get("request")?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        val canonical = api.canonicalRoute(route)
        val detail = api.inspectContainer(route)
        val kind = VPortalKinds.detailKind(detail, item.providerTitle, route)
        val resolved = when {
            kind == MediaKind.MOVIE -> item.copy(needsKindResolution = false)
            kind == MediaKind.SERIES || isBrowsableContainer(detail) -> {
                // A container of parts is browsable even if the portal does not
                // prove that it is a TV series. Never play an arbitrary child.
                item.copy(key = VodKey(sourceId, MediaKind.SERIES,
                    PlaylistIdentity.digest("vportal.series.request.v1", canonical)),
                    providerRoute = canonical, needsKindResolution = false, enrichment = null,
                    catalogAlias = item.key,
                    providerMetadata = item.providerMetadata.copy(externalIds = null))
            }
            else -> throw ProviderException(ProviderFailure.UNSUPPORTED)
        }
        currentCoroutineContext().ensureActive()
        validate()
        return resolved
    }

    private fun isBrowsableContainer(detail: com.google.gson.JsonObject): Boolean {
        if (VPortalKinds.text(detail, "type") != "multistream") return false
        val items = detail.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return false
        val types = items.map { it.takeIf { e -> e.isJsonObject }?.asJsonObject
            ?.let { row -> VPortalKinds.text(row, "type") } }
        return types.any { it in setOf("stream", "category", "multistream") } &&
            types.all { it in setOf("stream", "category", "multistream", "next", "search", "filter") }
    }

    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)
    override suspend fun details(key: VodKey) = provider(key).details(key)
    override suspend fun details(item: VodItem): VodItem =
        if (item.needsKindResolution) { validate(); item } else provider(item.key).details(item)
    override suspend fun seasons(series: VodKey) = this.series.seasons(series)
    override suspend fun seasons(series: VodItem) = this.series.seasons(series)
    override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?) =
        this.series.episodes(series, season, cursor)
    override suspend fun resolve(key: VodKey) = provider(key).resolve(key)
    override suspend fun resolve(item: VodItem): PlayableStream {
        require(!item.needsKindResolution)
        return provider(item.key).resolve(item)
    }
}
