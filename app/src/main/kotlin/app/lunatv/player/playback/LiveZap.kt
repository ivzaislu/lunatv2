package app.lunatv.player.playback

import app.lunatv.core.*

/** Transient snapshot of the active filtered catalog. Resolves the selected ref afresh for every attempt. */
internal class LiveZap(val rows: List<PlaylistListing>, private val sourceName: String,
    private val resolve: suspend (PlaylistRef) -> PlayableStream,
    private val onSelected: (String) -> Unit = {}, val groups: List<PlaylistGroup> = emptyList(),
    val sourceRows: List<PlaylistListing> = rows, val groupId: String? = null,
    private val sourceNames: Map<String, String> = emptyMap(),
    private val onRefSelected: (PlaylistRef) -> Unit = {}) {
    init { require(rows.size in 1..100_000 && rows.map { it.ref.stableId }.distinct().size == rows.size &&
        rows.groupBy { it.ref.sourceId }.values.all { group -> group.all { it.ref.generation == group.first().ref.generation } }) }
    fun forGroup(id: String?): LiveZap? {
        if (id != null && groups.none { it.id == id }) return null
        val selected = if (id == null) sourceRows else sourceRows.filter { it.groupId == id }
        if (selected.isEmpty()) return null
        return LiveZap(selected, sourceName, resolve, onSelected, groups, sourceRows, id, sourceNames, onRefSelected)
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
