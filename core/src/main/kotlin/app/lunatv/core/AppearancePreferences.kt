package app.lunatv.core

data class AppearancePreferences(val posterColumns: Int = 8, val showYear: Boolean = true,
    val showRating: Boolean = true, val showChannelLogos: Boolean = true, val previewEnabled: Boolean = true) {
    fun normalized() = copy(posterColumns = posterColumns.coerceIn(5, 8))
}
