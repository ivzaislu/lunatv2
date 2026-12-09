package app.lunatv.player.playback

import app.lunatv.core.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Playback holds this queue in memory. Resolve fresh URLs only on connection. */
internal class SeriesPlaybackQueue(
    private val repository: PlayableVodRepository,
    private val sourceName: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onEpisodeStarted: (VodItem) -> Unit = {}
) {
    private val episodes = SeriesEpisodeQueue(repository)

    fun launch(item: VodItem, preferences: PlaybackPreferences, startMs: Long = 0L): PlaybackLaunch {
        require(item.key.kind == MediaKind.EPISODE && item.key.sourceId in repository.sourceIds)
        return PlaybackLaunch(PlaybackRequest(PlaybackKind.VOD, startMs) { repository.resolve(item.key) },
            preferences, PlaybackInfo(item.title, sourceName), LibraryItem(LibraryKey.vod(item.key), item.title))
            .also { it.seriesTarget = SeriesPlaybackTarget(this, item) }
    }

    suspend fun next(item: VodItem, preferences: PlaybackPreferences): PlaybackLaunch? =
        withContext(dispatcher) { episodes.next(item) }?.let { launch(it, preferences) }

    fun started(item: VodItem) = onEpisodeStarted(item)
}

internal class SeriesPlaybackTarget(val queue: SeriesPlaybackQueue, val item: VodItem) {
    override fun toString() = "SeriesPlaybackTarget(redacted)"
}
