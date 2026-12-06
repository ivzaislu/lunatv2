package app.lunatv.player.playback

import app.lunatv.core.PlayableStream
import app.lunatv.core.PlaybackKind
import app.lunatv.core.PlaybackPreferences
import app.lunatv.core.PlaybackLocator
import app.lunatv.core.Provider
import app.lunatv.core.LibraryItem

/** The resolver is invoked on every connection attempt. Neither resolved URLs nor request
 * headers belong in saved state, navigation arguments, or application logs. */
class PlaybackRequest(
    val kind: PlaybackKind,
    val startMs: Long = 0,
    val resolve: suspend () -> PlayableStream,
) {
    override fun toString() = "PlaybackRequest(redacted)"
    companion object {
        fun direct(stream: PlayableStream, kind: PlaybackKind, startMs: Long = 0) =
            PlaybackRequest(kind, startMs) { stream }

        fun fromProvider(provider: Provider, locator: PlaybackLocator, kind: PlaybackKind, startMs: Long = 0) =
            PlaybackRequest(kind, startMs) { provider.resolve(locator) }
    }
}

class PlaybackInfo(val title: String, val sourceName: String, val number: String? = null) {
    override fun toString() = "PlaybackInfo(redacted)"
}

class PlaybackLaunch(val request: PlaybackRequest, val preferences: PlaybackPreferences, val info: PlaybackInfo? = null, val libraryItem: LibraryItem? = null) {
    internal var liveTarget: LiveTarget? = null
        private set
    internal constructor(request: PlaybackRequest, preferences: PlaybackPreferences, info: PlaybackInfo?,
                         libraryItem: LibraryItem?, target: LiveTarget) : this(request, preferences, info, libraryItem) {
        liveTarget = target
    }
    override fun toString() = "PlaybackLaunch(redacted)"
}
