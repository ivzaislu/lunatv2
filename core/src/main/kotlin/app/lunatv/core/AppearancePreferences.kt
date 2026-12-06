package app.lunatv.core

enum class PreviewMode { OFF, MANUAL, AUTOMATIC }

data class AppearancePreferences(val posterColumns: Int = 8, val showYear: Boolean = true,
    val showRating: Boolean = true, val showChannelLogos: Boolean = true, val previewEnabled: Boolean = true,
    val previewAutomatic: Boolean = false, val previewDelayMs: Int = 1500, val showChannelNumbers: Boolean = true,
    val showOsdClock: Boolean = true, val showOsdTechnical: Boolean = true, val osdLayout: OsdLayout = OsdLayout()) {
    val previewMode get() = if (!previewEnabled) PreviewMode.OFF else if (previewAutomatic) PreviewMode.AUTOMATIC else PreviewMode.MANUAL
    fun withPreviewMode(mode: PreviewMode) = copy(previewEnabled = mode != PreviewMode.OFF,
        previewAutomatic = mode == PreviewMode.AUTOMATIC)
    fun normalized() = copy(posterColumns = posterColumns.coerceIn(5, 8),
        previewDelayMs = previewDelayMs.takeIf { it in listOf(1000, 1500, 2000) } ?: 1500,
        previewAutomatic = previewEnabled && previewAutomatic, osdLayout = osdLayout.normalized())
}
