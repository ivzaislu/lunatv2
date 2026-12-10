package app.lunatv.player.data

internal enum class EpgMatchKind { MANUAL, EXACT, NAME, AMBIGUOUS, MISSING, INVALID_MANUAL, FOLDED_ID, RELAXED, ID_ALIAS }
internal data class EpgMatch(val id: String?, val kind: EpgMatchKind)
internal data class EpgMatchingStats(
    val total: Int = 0, val matched: Int = 0, val withProgramme: Int = 0,
    val manual: Int = 0, val exact: Int = 0, val name: Int = 0, val foldedId: Int = 0,
    val ambiguous: Int = 0, val invalidManual: Int = 0,
    val relaxed: Int = 0, val withId: Int = 0, val examples: List<String> = emptyList(), val idAlias: Int = 0, val textualId: Int = 0,
    val cacheHits: Long = 0, val cacheMisses: Long = 0
) {
    val unmatched get() = total - matched
    fun add(match: EpgMatch, hasProgramme: Boolean, hasId: Boolean = false, example: String? = null, hasTextualId: Boolean = false) = copy(
        total = total + 1, matched = matched + if (match.id != null) 1 else 0,
        withProgramme = withProgramme + if (hasProgramme) 1 else 0,
        manual = manual + if (match.kind == EpgMatchKind.MANUAL) 1 else 0,
        exact = exact + if (match.kind == EpgMatchKind.EXACT) 1 else 0,
        name = name + if (match.kind == EpgMatchKind.NAME) 1 else 0,
        foldedId = foldedId + if (match.kind == EpgMatchKind.FOLDED_ID) 1 else 0,
        ambiguous = ambiguous + if (match.kind == EpgMatchKind.AMBIGUOUS) 1 else 0,
        invalidManual = invalidManual + if (match.kind == EpgMatchKind.INVALID_MANUAL) 1 else 0,
        relaxed = relaxed + if (match.kind == EpgMatchKind.RELAXED) 1 else 0,
        withId = withId + if (hasId) 1 else 0,
        idAlias = idAlias + if (match.kind == EpgMatchKind.ID_ALIAS) 1 else 0,
        textualId = textualId + if (hasTextualId) 1 else 0,
        examples = if (match.id == null && example != null && examples.size < 8 && example !in examples) examples + example else examples)
    operator fun plus(other: EpgMatchingStats) = EpgMatchingStats(total + other.total, matched + other.matched,
        withProgramme + other.withProgramme, manual + other.manual, exact + other.exact, name + other.name,
        foldedId + other.foldedId, ambiguous + other.ambiguous, invalidManual + other.invalidManual,
        relaxed + other.relaxed, withId + other.withId, (examples + other.examples).distinct().take(8),
        idAlias + other.idAlias, textualId + other.textualId, cacheHits + other.cacheHits, cacheMisses + other.cacheMisses)
}
internal data class EpgPlaylistMatching(val source: CatalogSource, val stats: EpgMatchingStats)
internal data class EpgCoverage(val firstMs: Long?, val lastMs: Long?)
internal data class EpgMatchingReport(val playlists: List<EpgPlaylistMatching>, val coverage: EpgCoverage)


internal enum class EpgIssueFilter {
    ALL_CHANNELS, ALL, MISSING, AMBIGUOUS, INVALID_MANUAL, NO_PROGRAMME, MANUAL;
    fun accepts(match: EpgMatch, hasProgramme: Boolean): Boolean = when (this) {
        ALL_CHANNELS -> true
        ALL -> match.id == null || !hasProgramme
        MISSING -> match.kind == EpgMatchKind.MISSING
        AMBIGUOUS -> match.kind == EpgMatchKind.AMBIGUOUS
        INVALID_MANUAL -> match.kind == EpgMatchKind.INVALID_MANUAL
        NO_PROGRAMME -> match.id != null && !hasProgramme
        MANUAL -> match.kind == EpgMatchKind.MANUAL || match.kind == EpgMatchKind.INVALID_MANUAL
    }
}
internal data class EpgBindingIssue(val row: app.lunatv.core.PlaylistListing, val match: EpgMatch, val hasProgramme: Boolean)
internal data class EpgIssuePage(val rows: List<EpgBindingIssue>, val nextPage: Int?, val checked: Int)

/** Same reason in TV and LAN, including ordinary successful automatic matches. */
internal fun EpgBindingIssue.statusRes(): Int = when (match.kind) {
    EpgMatchKind.MISSING -> app.lunatv.player.R.string.epg_binding_missing
    EpgMatchKind.AMBIGUOUS -> app.lunatv.player.R.string.epg_binding_ambiguous
    EpgMatchKind.INVALID_MANUAL -> app.lunatv.player.R.string.epg_binding_invalid
    else -> when {
        !hasProgramme -> app.lunatv.player.R.string.epg_binding_no_programme
        match.kind == EpgMatchKind.MANUAL -> app.lunatv.player.R.string.epg_binding_manual
        else -> app.lunatv.player.R.string.epg_binding_matched
    }
}
