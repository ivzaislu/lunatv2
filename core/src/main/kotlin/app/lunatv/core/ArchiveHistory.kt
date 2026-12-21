package app.lunatv.core

/** Stable programme identity; neither a playlist generation nor a stream URL is persisted. */
data class ArchiveHistoryKey(val channel: GuideChannelKey, val programmeId: String,
                             val startMs: Long, val endMs: Long) {
    init {
        require(channel.sourceId.length <= 256 && channel.mediaId.length <= 8192 &&
            programmeId.isNotBlank() && programmeId.length <= 8192)
        require(startMs >= 0L && endMs > startMs)
    }
    val digest get() = PlaylistIdentity.digest("archive.history.v1", channel.sourceId,
        channel.mediaId, programmeId, startMs.toString(), endMs.toString())
    val durationMs get() = endMs - startMs
    override fun toString() = "ArchiveHistoryKey(redacted)"
}

data class ArchiveHistoryItem(val key: ArchiveHistoryKey, val title: String, val channelTitle: String,
                              val description: String? = null) {
    fun programme() = GuideProgramme(key.channel, key.programmeId, key.startMs, key.endMs, title, description)
    override fun toString() = "ArchiveHistoryItem(redacted)"
    companion object {
        fun from(programme: GuideProgramme, channelTitle: String) = ArchiveHistoryItem(
            ArchiveHistoryKey(programme.channel, programme.id, programme.startMs, programme.endMs),
            programme.title, channelTitle, programme.description)
    }
}

enum class ArchiveBookmarkTime { UPCOMING, ON_AIR, FINISHED }

object ArchiveHistoryPolicy {
    fun bookmarkTime(key: ArchiveHistoryKey, nowMs: Long): ArchiveBookmarkTime = when {
        nowMs < key.startMs -> ArchiveBookmarkTime.UPCOMING
        nowMs < key.endMs -> ArchiveBookmarkTime.ON_AIR
        else -> ArchiveBookmarkTime.FINISHED
    }

    /** Null means the provider's current position is unknown, not zero. */
    fun progress(key: ArchiveHistoryKey, segmentOffsetMs: Long, mediaPositionMs: Long,
                 mediaDurationMs: Long?, dynamicWindow: Boolean): WatchProgress? {
        if (dynamicWindow || mediaDurationMs == null || mediaDurationMs <= 0L ||
            segmentOffsetMs !in 0L until key.durationMs) return null
        val local = mediaPositionMs.coerceIn(0L, minOf(mediaDurationMs, key.durationMs - segmentOffsetMs))
        val position = segmentOffsetMs + local
        return WatchProgress(position, key.durationMs,
            position >= key.durationMs - minOf(60_000L, key.durationMs / 20L))
    }
}
