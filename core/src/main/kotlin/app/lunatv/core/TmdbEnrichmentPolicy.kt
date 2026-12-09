package app.lunatv.core

enum class TmdbField { TITLE, POSTER, BACKDROP, OVERVIEW, RATING, YEAR, GENRES, RUNTIME, CAST, DIRECTORS, TRAILER, EPISODE_STILL }
enum class TmdbFieldMode { PROVIDER, MISSING, PREFER }

/** Settings are scoped by sourceId, never by the selected/combined catalog. */
data class TmdbEnrichmentPolicy(val enabled: Boolean = true, val modes: Map<TmdbField, TmdbFieldMode> = emptyMap()) {
    fun mode(field: TmdbField): TmdbFieldMode = if (!enabled) TmdbFieldMode.PROVIDER
        else configuredMode(field)
    fun configuredMode(field: TmdbField): TmdbFieldMode =
        modes[field] ?: if (field == TmdbField.TITLE) TmdbFieldMode.PROVIDER else TmdbFieldMode.MISSING

    private fun present(p: VodMetadata, fallbackTitle: String?, field: TmdbField): Boolean {
        return when (field) {
            TmdbField.TITLE -> !p.title.isNullOrBlank() || !fallbackTitle.isNullOrBlank()
            TmdbField.POSTER -> ArtworkPolicy.url(p.poster) != null
            TmdbField.BACKDROP -> ArtworkPolicy.url(p.backdrop) != null
            TmdbField.EPISODE_STILL -> ArtworkPolicy.url(p.backdrop) != null || ArtworkPolicy.url(p.poster) != null
            TmdbField.OVERVIEW -> !p.overview.isNullOrBlank()
            TmdbField.RATING -> p.rating?.let { it.isFinite() && it > 0.0 && it <= 10.0 } == true
            TmdbField.YEAR -> p.year?.let { it in 1800..2200 } == true
            TmdbField.GENRES -> p.genres.any { it.isNotBlank() }
            TmdbField.RUNTIME -> (p.runtimeMinutes ?: 0) > 0
            TmdbField.CAST -> p.cast.any { it.isNotBlank() }
            TmdbField.DIRECTORS -> p.directors.any { it.isNotBlank() }
            TmdbField.TRAILER -> p.trailerYoutubeId?.let { TmdbMetadataRepository.isYoutubeTrailerId(it) } == true
        }
    }

    private fun allowed(p: VodMetadata, title: String?, field: TmdbField): Boolean =
        when (mode(field)) {
            TmdbFieldMode.PROVIDER -> false
            TmdbFieldMode.MISSING -> !present(p, title, field)
            TmdbFieldMode.PREFER -> true
        }

    private fun allowed(item: VodItem, field: TmdbField, unavailable: Set<TmdbField> = emptySet()): Boolean {
        if (item.key.kind == MediaKind.LIVE) return false
        if (item.key.kind == MediaKind.EPISODE && field !in episodeFields) return false
        if (item.key.kind != MediaKind.EPISODE && field == TmdbField.EPISODE_STILL) return false
        if (field == TmdbField.RUNTIME && item.key.kind == MediaKind.SERIES) return false
        return (field in artworkFields && field in unavailable && mode(field) == TmdbFieldMode.MISSING) ||
            allowed(item.providerMetadata, item.providerTitle, field)
    }

    private fun allowedSeason(season: VodSeason, field: TmdbField, unavailable: Set<TmdbField>) =
        (field == TmdbField.POSTER && field in unavailable && mode(field) == TmdbFieldMode.MISSING) ||
            allowed(season.providerMetadata, season.title, field)

    fun needsSeasonLookup(season: VodSeason, unavailable: Set<TmdbField> = emptySet()): Boolean =
        seasonFields.any { allowedSeason(season, it, unavailable) }

    fun selectSeason(season: VodSeason, raw: VodMetadata?, unavailable: Set<TmdbField> = emptySet()): VodMetadata? {
        if (raw == null || !needsSeasonLookup(season, unavailable)) return null
        fun use(field: TmdbField) = allowedSeason(season, field, unavailable)
        return VodMetadata(
            title = raw.title?.takeIf { use(TmdbField.TITLE) },
            overview = raw.overview?.takeIf { use(TmdbField.OVERVIEW) },
            poster = raw.poster?.takeIf { use(TmdbField.POSTER) && ArtworkPolicy.url(it) != null },
            rating = raw.rating?.takeIf { use(TmdbField.RATING) },
            year = raw.year?.takeIf { use(TmdbField.YEAR) })
    }

    fun needsLookup(item: VodItem, fields: Set<TmdbField> = TmdbField.entries.toSet(),
                    unavailable: Set<TmdbField> = emptySet()): Boolean =
        fields.any { allowed(item, it, unavailable) }

    /** Mask raw TMDB response, without touching provider identities or availability. */
    fun select(item: VodItem, raw: VodMetadata?, unavailable: Set<TmdbField> = emptySet()): VodMetadata? {
        if (raw == null || !needsLookup(item, unavailable = unavailable)) return null
        fun use(field: TmdbField) = allowed(item, field, unavailable)
        return VodMetadata(
            title = raw.title?.takeIf { use(TmdbField.TITLE) },
            originalTitle = raw.originalTitle?.takeIf { use(TmdbField.TITLE) },
            poster = raw.poster?.takeIf { use(TmdbField.POSTER) && ArtworkPolicy.url(it) != null },
            backdrop = raw.backdrop?.takeIf {
                use(if (item.key.kind == MediaKind.EPISODE) TmdbField.EPISODE_STILL else TmdbField.BACKDROP)
                    && ArtworkPolicy.url(it) != null
            },
            overview = raw.overview?.takeIf { use(TmdbField.OVERVIEW) },
            rating = raw.rating?.takeIf { use(TmdbField.RATING) },
            year = raw.year?.takeIf { use(TmdbField.YEAR) },
            genres = raw.genres.takeIf { use(TmdbField.GENRES) }.orEmpty(),
            runtimeMinutes = raw.runtimeMinutes?.takeIf { use(TmdbField.RUNTIME) },
            cast = raw.cast.takeIf { use(TmdbField.CAST) }.orEmpty(),
            directors = raw.directors.takeIf { use(TmdbField.DIRECTORS) }.orEmpty(),
            trailerYoutubeId = raw.trailerYoutubeId?.takeIf { use(TmdbField.TRAILER) }
        )
    }

    fun encode(): String = (if (enabled) "1" else "0") + ";" +
        TmdbField.entries.joinToString(",") { "${it.name}=${configuredMode(it).name}" }

    companion object {
        private val artworkFields = setOf(TmdbField.POSTER, TmdbField.BACKDROP, TmdbField.EPISODE_STILL)
        private val episodeFields = setOf(TmdbField.TITLE, TmdbField.OVERVIEW, TmdbField.RATING,
            TmdbField.YEAR, TmdbField.RUNTIME, TmdbField.CAST, TmdbField.DIRECTORS, TmdbField.EPISODE_STILL)
        private val seasonFields = setOf(TmdbField.TITLE, TmdbField.OVERVIEW, TmdbField.RATING,
            TmdbField.YEAR, TmdbField.POSTER)
        fun decode(value: String): TmdbEnrichmentPolicy {
            val enabled = value.substringBefore(';') == "1"
            val modes = value.substringAfter(';', "").split(',').mapNotNull { entry ->
                val field = TmdbField.entries.firstOrNull { it.name == entry.substringBefore('=') }
                val mode = TmdbFieldMode.entries.firstOrNull { it.name == entry.substringAfter('=', "") }
                if (field != null && mode != null) field to mode else null
            }.toMap()
            return TmdbEnrichmentPolicy(enabled, modes)
        }
    }
}
