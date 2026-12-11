package app.lunatv.player.playback

import app.lunatv.core.*
import app.lunatv.player.data.CatalogSource

/** Small policy/source identity, not a second catalogue or persisted queue. */
internal data class LiveQueueVisibility(
    val sources: List<CatalogSource>,
    val policies: Map<String, PlaylistGroupPolicy>,
    val query: CatalogQuery = CatalogQuery(),
    val useGroups: Boolean = true,
    // Preserve the exact bounded favorite queue when visibility changes.
    val favoriteOrder: List<LibraryKey>? = null
) {
    fun updated(saved: Map<String, PlaylistGroupPolicy>): LiveQueueVisibility = copy(
        policies = sources.associate { source ->
            val policy = saved[source.sourceId] ?: PlaylistGroupPolicy()
            source.sourceId to if (useGroups) policy else PlaylistGroupPolicy(hiddenChannels = policy.hiddenChannels)
        }
    )
    override fun toString() = "LiveQueueVisibility(redacted)"
}

/** Transient snapshot of the active filtered catalog. Resolves the selected ref afresh for every attempt. */
internal class LiveZap private constructor(val rows: List<PlaylistListing>, private val sourceName: String,
    private val resolve: suspend (PlaylistRef) -> PlayableStream,
    private val onSelected: (String) -> Unit, val groups: List<PlaylistGroup>,
    val sourceRows: List<PlaylistListing>, val groupId: String?,
    private val sourceNames: Map<String, String>,
    private val onRefSelected: (PlaylistRef) -> Unit,
    private val sourceIndex: PlaylistIndex?, private val indexedOrder: Boolean,
    val visibility: LiveQueueVisibility?) {

    constructor(rows: List<PlaylistListing>, sourceName: String, resolve: suspend (PlaylistRef) -> PlayableStream,
                onSelected: (String) -> Unit = {}, groups: List<PlaylistGroup> = emptyList(),
                sourceRows: List<PlaylistListing> = rows, groupId: String? = null,
                sourceNames: Map<String, String> = emptyMap(), onRefSelected: (PlaylistRef) -> Unit = {},
                sourceIndex: PlaylistIndex? = null, visibility: LiveQueueVisibility? = null) : this(rows, sourceName, resolve, onSelected, groups,
        sourceRows, groupId, sourceNames, onRefSelected, sourceIndex,
        sourceIndex != null && rows === sourceIndex.filtered(groupId, CatalogQuery()), visibility) {
        validateRows(sourceRows)
        if (rows !== sourceRows && !indexedOrder) validateRows(rows)
        require(rows.isNotEmpty())
        require(sourceIndex == null || sourceRows === sourceIndex.snapshotRows())
    }

    private companion object {
        fun validateRows(rows: List<PlaylistListing>) {
            require(rows.size in 1..100_000)
            val ids = HashSet<String>()
            val generations = HashMap<String, String>()
            for (row in rows) {
                val ref = row.ref
                require(ids.add(ref.stableId))
                require(generations.getOrPut(ref.sourceId) { ref.generation } == ref.generation)
            }
        }
    }

    fun positionOf(ref: PlaylistRef): Int =
        if (indexedOrder) requireNotNull(sourceIndex).positionOf(ref, groupId)
        else rows.indexOfFirst { it.ref === ref || (it.ref.sourceId == ref.sourceId &&
            it.ref.generation == ref.generation && it.ref.ordinal == ref.ordinal && it.ref.stableId == ref.stableId) }

    fun forGroup(id: String?): LiveZap? {
        if (id != null && groups.none { it.id == id }) return null
        val selected = sourceIndex?.filtered(id, CatalogQuery()) ?:
            if (id == null) sourceRows else sourceRows.filter { it.groupId == id }
        if (selected.isEmpty()) return null
        if (selected === rows && id == groupId) return this
        // A group is a subset of the already validated source rows. Do not
        // allocate another uniqueness set or revalidate its generations.
        return LiveZap(selected, sourceName, resolve, onSelected, groups, sourceRows, id, sourceNames,
            onRefSelected, sourceIndex, sourceIndex != null, visibility?.copy(query = CatalogQuery()))
    }

    /** Rebase against a newly filtered local index, retaining the current stream
     * identity and navigation callbacks. No resolver or selection callback here. */
    fun reproject(index: PlaylistIndex, policy: LiveQueueVisibility, ref: PlaylistRef): LiveTarget? {
        val current = index.find(ref.stableId)?.takeIf {
            it.ref.sourceId == ref.sourceId && it.ref.generation == ref.generation && it.ref.ordinal == ref.ordinal
        } ?: return null
        policy.favoriteOrder?.let { order ->
            val wanted = order.groupBy { it.sourceId }.mapValues { (_, keys) -> keys.associateBy { it.mediaId } }
            val byKey = index.snapshotRows().asSequence().mapNotNull { row ->
                wanted[row.ref.sourceId]?.get(row.ref.stableId)?.let { it to row }
            }.toMap()
            val candidates = order.mapNotNull(byKey::get)
            val position = candidates.indexOfFirst { it.ref === current.ref }
            if (position < 0) return null
            return LiveTarget(LiveZap(candidates, sourceName, resolve, onSelected,
                sourceNames = sourceNames, onRefSelected = onRefSelected, visibility = policy),
                position, current.ref)
        }
        val group = groupId?.takeIf { id -> index.groups.any { it.id == id } && current.groupId == id }
        val candidates = index.filtered(group, policy.query)
        val position = candidates.indexOfFirst { it.ref === current.ref }
        if (position < 0) return null
        val queue = LiveZap(candidates, sourceName, resolve, onSelected, index.groups,
            index.snapshotRows(), group, sourceNames, onRefSelected, index, policy)
        return LiveTarget(queue, position, current.ref)
    }
    fun nearby(index: Int): List<PlaylistListing> {
        val start = (index - 25).coerceIn(0, (rows.size - 50).coerceAtLeast(0))
        return rows.subList(start, minOf(rows.size, start + 50))
    }
    fun archiveLaunch(index: Int, programme: GuideProgramme, preferences: PlaybackPreferences,
                      segmentResolver: (suspend (PlaylistRef, GuideProgramme, Long) -> ResolvedArchiveSegment)? = null,
                      resumeMs: Long = 0L, serverResume: Boolean = false, serverSeekStepMs: Long = 1000L,
                      resolveArchive: suspend (PlaylistRef, GuideProgramme) -> PlayableStream): PlaybackLaunch? {
        val row = rows.getOrNull(index) ?: return null
        if (programme.channel != GuideChannelKey.live(row)) return null
        val segment: (suspend (Long) -> ResolvedArchiveSegment)? =
            if (segmentResolver == null) null else { offset -> segmentResolver(row.ref, programme, offset) }
        return PlaybackLaunch(PlaybackRequest(PlaybackKind.ARCHIVE) { resolveArchive(row.ref, programme) },
            preferences, PlaybackInfo(programme.title, row.title), null, LiveTarget(this, index, row.ref), programme,
            segment, if (serverResume) ArchiveSeekPolicy.serverTarget(programme, resumeMs, serverSeekStepMs) else 0L,
            if (serverResume) 0L else ArchiveSeekPolicy.position(programme, resumeMs))
    }

    fun launch(index: Int, preferences: PlaybackPreferences): PlaybackLaunch? {
        val row = rows.getOrNull(index) ?: return null
        onSelected(row.ref.stableId)
        onRefSelected(row.ref)
        return PlaybackLaunch(PlaybackRequest(PlaybackKind.LIVE) { resolve(row.ref) }, preferences,
            PlaybackInfo(row.title, sourceNames[row.ref.sourceId] ?: sourceName, row.number), LibraryItem(LibraryKey.live(row), row.title),
            LiveTarget(this, index, row.ref))
    }
}
internal class LiveTarget(val queue: LiveZap, val index: Int, val ref: PlaylistRef) {
    fun sameChannel(other: LiveTarget?): Boolean = other != null &&
        ref.sourceId == other.ref.sourceId && ref.generation == other.ref.generation &&
        ref.ordinal == other.ref.ordinal && ref.stableId == other.ref.stableId
    fun move(direction: Int, preferences: PlaybackPreferences): PlaybackLaunch? {
        require(direction == -1 || direction == 1)
        return queue.launch(index + direction, preferences)
    }
}
