package app.lunatv.core

/** Source-scoped stable identity, never a playback URL or ordinal. */
data class LibraryKey(val sourceId: String, val kind: MediaKind, val mediaId: String) {
    init {
        require(sourceId.isNotBlank() && sourceId.length <= 256 && sourceId.none { it.isISOControl() })
        require(mediaId.isNotBlank() && mediaId.length <= 8192 && mediaId.none { it.isISOControl() })
    }
    val digest get() = PlaylistIdentity.digest("library.v1", sourceId, kind.name, mediaId)
    override fun toString() = "LibraryKey(redacted)"
    companion object {
        fun live(row: PlaylistListing) = LibraryKey(row.ref.sourceId, MediaKind.LIVE, row.ref.stableId)
        fun vod(key: VodKey) = LibraryKey(key.sourceId, key.kind, key.mediaId)
    }
}
data class LibraryItem(val key: LibraryKey, val title: String) {
    override fun toString() = "LibraryItem(redacted)"
}
data class WatchProgress(val positionMs: Long = 0, val durationMs: Long? = null, val completed: Boolean = false) {
    val resumeMs get() = if (!completed && durationMs != null && positionMs >= 10_000 &&
        positionMs < durationMs) positionMs else 0L
}
object HistoryPolicy {
    fun progress(kind: MediaKind, positionMs: Long, durationMs: Long?, seekable: Boolean, ended: Boolean): WatchProgress {
        if (kind != MediaKind.MOVIE && kind != MediaKind.EPISODE) return WatchProgress()
        val duration = durationMs?.takeIf { it > 0 }
        if (!seekable || duration == null) return WatchProgress(completed = ended)
        val position = positionMs.coerceIn(0, duration)
        return WatchProgress(position, duration, ended || position >= duration - minOf(60_000L, duration / 20))
    }
}
