package app.lunatv.core

enum class TmdbField { TITLE, POSTER, BACKDROP, OVERVIEW, RATING, YEAR, GENRES, RUNTIME, CAST, DIRECTORS, TRAILER }
enum class TmdbFieldMode { PROVIDER, MISSING, PREFER }

/** Settings are scoped by sourceId, never by the selected/combined catalog. */
data class TmdbEnrichmentPolicy(val enabled: Boolean = true, val modes: Map<TmdbField, TmdbFieldMode> = emptyMap()) {
    fun mode(field: TmdbField): TmdbFieldMode = if (!enabled) TmdbFieldMode.PROVIDER
        else configuredMode(field)
    fun configuredMode(field: TmdbField): TmdbFieldMode =
        modes[field] ?: if (field == TmdbField.TITLE) TmdbFieldMode.PROVIDER else TmdbFieldMode.MISSING

    private fun present(item: VodItem, field: TmdbField): Boolean {
        val p = item.providerMetadata
        return when (field) {
            TmdbField.TITLE -> !p.title.isNullOrBlank() || item.providerTitle.isNotBlank()
            TmdbField.POSTER -> ArtworkPolicy.url(p.poster) != null
            TmdbField.BACKDROP -> ArtworkPolicy.url(p.backdrop) != null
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

    private fun allowed(item: VodItem, field: TmdbField): Boolean {
        if (item.key.kind !in setOf(MediaKind.MOVIE, MediaKind.SERIES)) return false
        if (field == TmdbField.RUNTIME && item.key.kind != MediaKind.MOVIE) return false
        return when (mode(field)) {
            TmdbFieldMode.PROVIDER -> false
            TmdbFieldMode.MISSING -> !present(item, field)
            TmdbFieldMode.PREFER -> true
        }
    }

    fun needsLookup(item: VodItem, fields: Set<TmdbField> = TmdbField.entries.toSet()): Boolean =
        fields.any { allowed(item, it) }

    /** Mask raw TMDB response, without touching provider identities or availability. */
    fun select(item: VodItem, raw: VodMetadata?): VodMetadata? {
        if (raw == null || !needsLookup(item)) return null
        return VodMetadata(
            title = raw.title?.takeIf { allowed(item, TmdbField.TITLE) },
            originalTitle = raw.originalTitle?.takeIf { allowed(item, TmdbField.TITLE) },
            poster = raw.poster?.takeIf { allowed(item, TmdbField.POSTER) && ArtworkPolicy.url(it) != null },
            backdrop = raw.backdrop?.takeIf { allowed(item, TmdbField.BACKDROP) && ArtworkPolicy.url(it) != null },
            overview = raw.overview?.takeIf { allowed(item, TmdbField.OVERVIEW) },
            rating = raw.rating?.takeIf { allowed(item, TmdbField.RATING) },
            year = raw.year?.takeIf { allowed(item, TmdbField.YEAR) },
            genres = raw.genres.takeIf { allowed(item, TmdbField.GENRES) }.orEmpty(),
            runtimeMinutes = raw.runtimeMinutes?.takeIf { allowed(item, TmdbField.RUNTIME) },
            cast = raw.cast.takeIf { allowed(item, TmdbField.CAST) }.orEmpty(),
            directors = raw.directors.takeIf { allowed(item, TmdbField.DIRECTORS) }.orEmpty(),
            trailerYoutubeId = raw.trailerYoutubeId?.takeIf { allowed(item, TmdbField.TRAILER) }
        )
    }

    fun encode(): String = (if (enabled) "1" else "0") + ";" +
        TmdbField.entries.joinToString(",") { "${it.name}=${configuredMode(it).name}" }

    companion object {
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
