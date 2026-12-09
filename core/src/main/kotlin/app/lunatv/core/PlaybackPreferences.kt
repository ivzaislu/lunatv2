package app.lunatv.core

enum class BufferProfile(val minMs: Int, val maxMs: Int, val startMs: Int, val rebufferMs: Int) {
    FAST(4000, 15000, 600, 1500),
    BALANCED(12000, 35000, 1200, 3000),
    STABLE(25000, 60000, 2500, 6000)
}

enum class PictureMode { FIT, FILL, ZOOM }
enum class VideoQuality(val maxHeight: Int) { AUTO(Int.MAX_VALUE), SD(576), HD(720), FULL_HD(1080), UHD(2160) }
enum class AudioOutput { AUTO, PCM, STEREO }
enum class VideoDecoder { AUTO, HARDWARE, SOFTWARE }
enum class AudioDecoder { AUTO, SYSTEM, SOFTWARE }
enum class AudioLanguage(val tag: String?) { AUTO(null), RUSSIAN("ru"), GERMAN("de"), ENGLISH("en") }
enum class SubtitleLanguage(val tag: String?) { OFF(null), AUTO(null), RUSSIAN("ru"), GERMAN("de"), ENGLISH("en") }
enum class PlaybackKind { LIVE, VOD, ARCHIVE, TIMESHIFT, RECORDING }

data class PlaybackPreferences(
    val buffer: BufferProfile = BufferProfile.BALANCED,
    val picture: PictureMode = PictureMode.FIT,
    val quality: VideoQuality = VideoQuality.AUTO,
    val audioLanguage: AudioLanguage = AudioLanguage.AUTO,
    val subtitleLanguage: SubtitleLanguage = SubtitleLanguage.OFF,
    val subtitleTextSize: SubtitleTextSize = SubtitleTextSize.NORMAL,
    val decoderFallback: Boolean = true,
    val osdSeconds: Int = 5,
    val osdOpacity: Int = 90,
    val osdOnStart: Boolean = true,
    val autoFrameRate: Boolean = false,
    val audioOutput: AudioOutput = AudioOutput.AUTO,
    val menuAction: RemoteBindingAction = RemoteBindingAction.OPTIONS,
    val infoAction: RemoteBindingAction = RemoteBindingAction.INFO,
    val menuDoubleAction: RemoteBindingAction? = null,
    val menuHoldAction: RemoteBindingAction? = null,
    val infoDoubleAction: RemoteBindingAction? = null,
    val infoHoldAction: RemoteBindingAction? = null,
    val vodSpeed: Float = 1f,
    val extraRemoteActions: Map<RemoteButton, RemotePressActions> = emptyMap(),
    val videoDecoder: VideoDecoder = VideoDecoder.AUTO,
    val audioDecoder: AudioDecoder = AudioDecoder.AUTO,
) {
    fun resetPlaybackOnly() = PlaybackPreferences().copy(menuAction = menuAction, infoAction = infoAction,
        menuDoubleAction = menuDoubleAction, menuHoldAction = menuHoldAction,
        infoDoubleAction = infoDoubleAction, infoHoldAction = infoHoldAction, extraRemoteActions = extraRemoteActions)
    fun normalized() = copy(vodSpeed = PlaybackSpeedPolicy.normalize(vodSpeed), osdSeconds = osdSeconds.coerceIn(2, 20), osdOpacity = osdOpacity.coerceIn(50, 100))
}

/** Single session-local recovery; never overwrite a user's decoder choice.
 * Explicit PCM or stereo output remains explicit. AUTO may fall back to stereo. */
object AudioRecovery {
    fun next(preferences: PlaybackPreferences): PlaybackPreferences? {
        if (!preferences.decoderFallback || preferences.audioDecoder != AudioDecoder.AUTO) return null
        return preferences.copy(audioDecoder = AudioDecoder.SOFTWARE,
            audioOutput = if (preferences.audioOutput == AudioOutput.AUTO) AudioOutput.STEREO else preferences.audioOutput)
    }
}

/** Pure recovery policy. The controller must re-resolve provider locators before retries. */
object PlaybackRecovery {
    private val delays = listOf(1000L, 2000L, 4000L, 8000L, 15000L)
    fun delayMs(attempt: Int): Long? = delays.getOrNull(attempt)
    fun retryHttp(code: Int): Boolean = code == 408 || code == 429 || code in 500..599
}
