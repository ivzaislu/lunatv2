package app.lunatv.player.navigation

enum class Section { TV, MOVIES, SERIES, VPORTAL, FAVORITES, HISTORY, SETTINGS }

/** Provider-specific navigation is visible only while its catalogue is available. */
internal fun menuSections(hasVPortal: Boolean): List<Section> =
    Section.entries.filter { it != Section.VPORTAL || hasVPortal }
typealias SourceKind = app.lunatv.core.SourceKind

data class Navigation(
    val section: Section = Section.TV,
    val choosingSource: Boolean = false,
    val source: SourceKind? = null,
) {
    fun select(section: Section) = Navigation(section)
    fun addSource() = copy(choosingSource = true, source = null)
    fun choose(kind: SourceKind) = if (choosingSource) copy(source = kind) else this
    fun back(): Navigation? = when {
        source != null -> copy(source = null)
        choosingSource -> copy(choosingSource = false)
        section != Section.TV -> Navigation()
        else -> null
    }
}
