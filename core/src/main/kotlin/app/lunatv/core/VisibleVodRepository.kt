package app.lunatv.core

import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

fun vodGroupId(sourceId: String, kind: MediaKind, categoryId: String): String =
    PlaylistIdentity.digest("vod.group.v1", sourceId, kind.name, categoryId)

/** Revision includes rules so previously loaded hidden cards/cursors cannot survive a rule change. */
fun vodPolicyRevision(policy: PlaylistGroupPolicy): String = PlaylistIdentity.digest(
    "vod.visibility.v1", policy.alphabetical.toString(), policy.showNew.toString(),
    policy.disabledPrefixes.sorted().joinToString("|"),
    *policy.overrides.toSortedMap().map { (id, value) -> "$id:$value" }.toTypedArray()
)

/** Source-local category routing. Unrestricted All keeps the provider's original
 * pagination. Restricted All enumerates only enabled categories on demand.
 * Details/playback remain delegated by the original provider identity. */
class VisibleVodRepository(private val delegate: PlayableVodRepository, private val kind: MediaKind,
                           private val policy: PlaylistGroupPolicy) : PlayableVodRepository by delegate {
    init { require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES) }
    val restricted get() = policy.restrictsGroups
    override val supportsSearch get() = delegate.supportsSearch && !(restricted && delegate.searchRequiresAll)
    private data class Groups(val rows: List<VodCategory>, val allowed: Set<String>, val fingerprint: String)
    @Volatile private var groups: Groups? = null
    private val revision = vodPolicyRevision(policy)

    fun replaceCategories(rows: List<VodCategory>): List<VodCategory> {
        val visible = rows.filter { policy.visible(vodGroupId(sourceId, kind, it.id), it.title) }
            .let { if (policy.alphabetical) it.sortedBy { row -> row.title.lowercase(Locale.ROOT) } else it }
        groups = Groups(visible, visible.mapTo(HashSet()) { it.id },
            PlaylistIdentity.digest("vod.visible.route", revision, *visible.map { it.id }.toTypedArray()))
        return visible
    }

    override suspend fun categories(kind: MediaKind): List<VodCategory> {
        require(kind == this.kind)
        return groups?.rows ?: replaceCategories(delegate.categories(kind))
    }

    override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?): VodPage =
        queryPage(kind, categoryId, VodQuery(), cursor)

    override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
        require(kind == this.kind)
        if (!restricted) return delegate.queryPage(kind, categoryId, query, cursor)
        if (query.order !in supportedOrders || (categoryId == null && query.order != VodOrder.SOURCE))
            throw ProviderException(ProviderFailure.UNSUPPORTED)
        val snapshot = groups ?: run { categories(kind); requireNotNull(groups) }
        if (categoryId != null) {
            if (categoryId !in snapshot.allowed) return VodPage(emptyList())
            return delegate.queryPage(kind, categoryId, query, cursor)
        }
        if (snapshot.rows.isEmpty()) return VodPage(emptyList())
        val scope = PlaylistIdentity.digest("vod.visible.page.v1", snapshot.fingerprint, kind.name,
            query.text, query.year?.toString().orEmpty(), query.order.name)
        val parts = cursor?.opaque?.split(':', limit = 3)
        if (parts != null && (parts.size != 3 || parts[0] != scope)) throw ProviderException(ProviderFailure.INCOMPLETE)
        var index = parts?.get(1)?.toIntOrNull() ?: if (parts == null) 0 else throw ProviderException(ProviderFailure.INCOMPLETE)
        if (index !in snapshot.rows.indices) throw ProviderException(ProviderFailure.INCOMPLETE)
        var inner = parts?.get(2)?.takeIf(String::isNotEmpty)?.let(::PageCursor)
        while (index < snapshot.rows.size) {
            currentCoroutineContext().ensureActive()
            val result = VodPagePolicy.catalog(sourceId, kind,
                delegate.queryPage(kind, snapshot.rows[index].id, query, inner), delegate.mixedCatalog)
            require(result.next == null || result.next.opaque.isNotBlank() && result.next.opaque != inner?.opaque)
            val nextIndex = if (result.next != null) index else index + 1
            val next = if (nextIndex < snapshot.rows.size)
                PageCursor("$scope:$nextIndex:${result.next?.opaque.orEmpty()}") else null
            if (result.items.isNotEmpty()) return VodPage(result.items, next)
            require(result.next == null)
            index++
            inner = null
        }
        return VodPage(emptyList())
    }
}
