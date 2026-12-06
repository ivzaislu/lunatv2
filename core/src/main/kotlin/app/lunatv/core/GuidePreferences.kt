package app.lunatv.core

/** Refresh is on-demand when automatic updates are disabled. */
data class GuidePreferences(
    val automaticRefresh: Boolean = true,
    val refreshHours: Int = 6,
    val showNowNext: Boolean = true,
    val showProgress: Boolean = true
) {
    fun normalized() = copy(refreshHours = refreshHours.takeIf { it in HOURS } ?: 6)
    val refreshMs get() = normalized().refreshHours * 3600000L

    companion object {
        val HOURS = listOf(1, 3, 6, 12, 24)
    }
}
