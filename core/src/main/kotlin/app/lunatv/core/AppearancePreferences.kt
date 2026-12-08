package app.lunatv.core

enum class LogoOrigin { PLAYLIST, EPG }

enum class ChannelLogoSource(val origins: List<LogoOrigin>) {
    PLAYLIST_FIRST(listOf(LogoOrigin.PLAYLIST, LogoOrigin.EPG)),
    EPG_FIRST(listOf(LogoOrigin.EPG, LogoOrigin.PLAYLIST)),
    PLAYLIST_ONLY(listOf(LogoOrigin.PLAYLIST)),
    EPG_ONLY(listOf(LogoOrigin.EPG));

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.name == value } ?: PLAYLIST_FIRST
    }

    /** Resolve lazily: never request a fallback if the preferred image succeeded. */
    suspend fun <T : Any> firstAvailable(load: suspend (LogoOrigin) -> T?): T? {
        for (origin in origins) load(origin)?.let { return it }
        return null
    }
}

enum class PreviewMode { OFF, MANUAL, AUTOMATIC }

data class AppearancePreferences(val posterColumns: Int = 8, val showYear: Boolean = true,
    val showRating: Boolean = true, val showChannelLogos: Boolean = true, val previewEnabled: Boolean = true,
    val previewAutomatic: Boolean = false, val previewDelayMs: Int = 1500, val showChannelNumbers: Boolean = true,
    val showOsdClock: Boolean = true, val showOsdTechnical: Boolean = true, val osdLayout: OsdLayout = OsdLayout(),
    val channelLogoSource: ChannelLogoSource = ChannelLogoSource.PLAYLIST_FIRST) {
    val previewMode get() = if (!previewEnabled) PreviewMode.OFF else if (previewAutomatic) PreviewMode.AUTOMATIC else PreviewMode.MANUAL
    fun withPreviewMode(mode: PreviewMode) = copy(previewEnabled = mode != PreviewMode.OFF,
        previewAutomatic = mode == PreviewMode.AUTOMATIC)
    fun normalized() = copy(posterColumns = posterColumns.coerceIn(5, 8),
        previewDelayMs = previewDelayMs.takeIf { it in listOf(1000, 1500, 2000) } ?: 1500,
        previewAutomatic = previewEnabled && previewAutomatic, osdLayout = osdLayout.normalized())
}
