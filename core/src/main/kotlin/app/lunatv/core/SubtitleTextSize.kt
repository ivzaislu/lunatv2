package app.lunatv.core

/** NORMAL preserves authored font sizes. Other presets override font size only, not cue styling. */
enum class SubtitleTextSize(val percent: Int) {
    SMALL(75), NORMAL(100), LARGE(125), EXTRA_LARGE(150);

    val scale: Float get() = percent / 100f
    val preserveEmbeddedFontSizes: Boolean get() = this == NORMAL

    companion object {
        fun fromStoredName(value: String?): SubtitleTextSize =
            entries.firstOrNull { it.name == value } ?: NORMAL
    }
}
