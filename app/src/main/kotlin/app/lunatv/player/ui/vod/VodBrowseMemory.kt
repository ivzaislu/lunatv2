package app.lunatv.player.ui.vod

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import app.lunatv.core.*
import app.lunatv.player.data.MovieSource
import app.lunatv.player.data.SourceRepository
import app.lunatv.player.data.movieBrowseRepository
import app.lunatv.player.data.seriesRepository

/** Session-only UI state. Two catalogs, three recent category/query views each.
 * No streams, credentials or on-disk catalog copies. Large inactive feeds are dropped.
 */
internal val LocalVodBrowseMemory = staticCompositionLocalOf<VodBrowseMemory?> { null }

internal data class VodEpisodePosition(val series: VodKey, val season: Int, val episode: VodKey? = null)

internal class VodViewport {
    var actionsKey by mutableStateOf<VodKey?>(null)
    var episodesOpen by mutableStateOf(false)
    var episodePosition by mutableStateOf<VodEpisodePosition?>(null)
    fun closeActions() {
        episodesOpen = false
        actionsKey = null
        episodePosition = null
    }
    var feed by mutableStateOf(VodFeed())
    var focused by mutableStateOf<VodKey?>(null)
    val grid = LazyGridState()
}

internal class VodBrowseSession {
    var selected by mutableStateOf<VodKey?>(null)
    var category by mutableStateOf<String?>(null)
    // A null category is also an explicit All selection. Do not confuse it
    // with an uninitialized screen that has never selected a group.
    var categoryInitialized by mutableStateOf(false)
    var query by mutableStateOf(VodQuery())
    private val views = LinkedHashMap<Pair<String?, VodQuery>, VodViewport>(4, 0.75f, true)
    var groupRouteVersion by mutableStateOf<String?>(null)
        private set
    fun updateGroupRoutes(signature: String) {
        if (groupRouteVersion == signature) return
        if (groupRouteVersion != null) {
            views.clear()
            selected = null
        }
        groupRouteVersion = signature
    }
    fun view(category: String?, query: VodQuery): VodViewport {
        val key = category to query
        val value = views.getOrPut(key) { VodViewport() }
        trim(key)
        return value
    }
    // Preserve the active viewport (including large feeds) across player entry,
    // disposal and restoration. Only inactive category/query views are evicted.
    fun trim(active: Pair<String?, VodQuery> = category to query) {
        var entries = 0L
        var weight = 0L
        var count = 0
        val inactive = views.entries.filter { it.key != active }.asReversed()
        for ((key, viewport) in inactive) {
            val rows = viewport.feed.items
            val size = rows.sumOf(VodMemoryWeight::item)
            if (count >= 2 || entries + rows.size > 1200L || weight + size > 1_000_000L)
                views.remove(key)
            else {
                count++
                entries += rows.size
                weight += size
            }
        }
    }
}

internal class VodBrowseMemory {
    // Keep at most one real movie snapshot so returning from the player
    // cannot append a page from a different provider ordering.
    private var activeMovie: Pair<MovieSource, PlayableVodRepository>? = null
    fun movies(source: MovieSource, repository: SourceRepository): PlayableVodRepository {
        activeMovie?.takeIf { it.first == source }?.let { return it.second }
        activeMovie?.let { clear(it.first.id, MediaKind.MOVIE) }
        return movieBrowseRepository(source, repository).also { activeMovie = source to it }
    }
    fun pruneMovies(available: List<MovieSource>) {
        activeMovie?.takeUnless { it.first in available }?.let { clear(it.first.id, MediaKind.MOVIE) }
    }

    private var activeSeries: Pair<MovieSource, PlayableVodRepository>? = null
    fun series(source: MovieSource, repository: SourceRepository): PlayableVodRepository {
        activeSeries?.takeIf { it.first == source }?.let { return it.second }
        activeSeries?.let { clear(it.first.id, MediaKind.SERIES) }
        return seriesRepository(source, repository).also { activeSeries = source to it }
    }
    fun pruneSeries(available: List<MovieSource>) {
        activeSeries?.takeUnless { it.first in available }?.let { clear(it.first.id, MediaKind.SERIES) }
    }

    private data class Combined(val sources: List<MovieSource>, val policies: Map<String, PlaylistGroupPolicy>,
                                val repository: CombinedVodRepository)
    private val combined = mutableMapOf<MediaKind, Combined>()

    fun all(sources: List<MovieSource>, kind: MediaKind, repository: SourceRepository,
            policies: Map<String, PlaylistGroupPolicy> = emptyMap()): CombinedVodRepository {
        combined[kind]?.takeIf { it.sources == sources && it.policies == policies }?.let { return it.repository }
        clearAll(kind)
        if (kind == MediaKind.SERIES) activeSeries?.let { clear(it.first.id, kind) }
        else activeMovie?.let { clear(it.first.id, kind) }
        val parts = sources.map { source ->
            val base = if (kind == MediaKind.SERIES) seriesRepository(source, repository)
                else movieBrowseRepository(source, repository)
            withVodGroups(base, kind, policies[source.id])
        }
        val value = CombinedVodRepository(parts, vodBrowseRevision(allRevision(sources), policies))
        combined[kind] = Combined(sources.toList(), policies.toMap(), value)
        return value
    }

    fun clearAll(kind: MediaKind) {
        combined.remove(kind)
        sessions.keys.removeAll { it.first == "vod:all" && it.second == kind }
    }

    private val sessions = LinkedHashMap<Triple<String, MediaKind, String>, VodBrowseSession>(3, 0.75f, true)
    fun session(source: String, kind: MediaKind, revision: String = ""): VodBrowseSession {
        sessions.values.forEach { it.trim() }
        sessions.keys.removeAll { it.first == source && it.second == kind && it.third != revision }
        val value = sessions.getOrPut(Triple(source, kind, revision)) { VodBrowseSession() }
        while (sessions.size > 2) sessions.remove(sessions.keys.first())
        return value
    }
    fun clear(source: String, kind: MediaKind) {
        sessions.keys.removeAll { it.first == source && it.second == kind }
        if (kind == MediaKind.MOVIE && activeMovie?.first?.id == source) activeMovie = null
        if (kind == MediaKind.SERIES && activeSeries?.first?.id == source) activeSeries = null
    }
}

internal fun allRevision(sources: List<MovieSource>): String =
    PlaylistIdentity.digest("vod.all.revision", *sources.flatMap { listOf(it.id, it.revision) }.toTypedArray())


internal fun withVodGroups(base: PlayableVodRepository, kind: MediaKind, policy: PlaylistGroupPolicy?): PlayableVodRepository =
    if (policy == null || policy == PlaylistGroupPolicy()) base else VisibleVodRepository(base, kind, policy)

internal fun vodBrowseRevision(base: String, policies: Map<String, PlaylistGroupPolicy>): String =
    if (policies.isEmpty()) base else PlaylistIdentity.digest("vod.browse.groups", base,
        *policies.toSortedMap().flatMap { (id, policy) -> listOf(id, vodPolicyRevision(policy)) }.toTypedArray())
