package app.lunatv.player.data

import app.lunatv.core.*
import app.lunatv.player.data.artwork.ArtworkLoader
import kotlinx.coroutines.withTimeoutOrNull

// Shared root poster decode size for grid, detail and failure checks.
internal const val VOD_ROOT_POSTER_SIDE = LibraryMetadataPolicy.POSTER_SIDE

/** Only a completed failed load is temporarily missing. No provider metadata mutation. */
internal suspend fun ArtworkLoader.failedProviderArtwork(item: VodItem, policy: TmdbEnrichmentPolicy,
    probePoster: Boolean = true, probeBackdrop: Boolean = true,
    backgroundVod: Boolean = false): Set<TmdbField> {
    val scope = "vod:${item.key.sourceId}"
    val p = item.providerMetadata
    suspend fun failed(urls: List<String?>, side: Int, probe: Boolean): Boolean {
        val valid = urls.mapNotNull(ArtworkPolicy::url).distinct()
        if (valid.isEmpty()) return false
        if (probe) withTimeoutOrNull(1200L) { load(scope, valid, side, backgroundVod = backgroundVod) }
        return valid.all { knownUnavailable(scope, it, side) }
    }
    val result = mutableSetOf<TmdbField>()
    if (item.key.kind == MediaKind.EPISODE) {
        if (policy.mode(TmdbField.EPISODE_STILL) == TmdbFieldMode.MISSING &&
            failed(listOf(p.backdrop, p.poster), 256, probePoster)) result.add(TmdbField.EPISODE_STILL)
    } else {
        if (policy.mode(TmdbField.POSTER) == TmdbFieldMode.MISSING &&
            failed(listOf(p.poster), VOD_ROOT_POSTER_SIDE, probePoster)) result.add(TmdbField.POSTER)
        if (policy.mode(TmdbField.BACKDROP) == TmdbFieldMode.MISSING &&
            failed(listOf(p.backdrop), 1024, probeBackdrop)) result.add(TmdbField.BACKDROP)
    }
    return result
}

internal fun VodMetadata?.appliedFields(): Int = if (this == null) 0 else listOf(
    !title.isNullOrBlank() || !originalTitle.isNullOrBlank(), !overview.isNullOrBlank(),
    year != null, runtimeMinutes != null, !poster.isNullOrBlank(), !backdrop.isNullOrBlank(),
    genres.isNotEmpty(), rating != null, cast.isNotEmpty(), directors.isNotEmpty(),
    !trailerYoutubeId.isNullOrBlank()).count { it }

internal fun VodMetadata?.fallbackFields(failed: Set<TmdbField>): Int {
    if (this == null) return 0
    return failed.count {
        when (it) {
            TmdbField.POSTER -> !poster.isNullOrBlank()
            TmdbField.BACKDROP, TmdbField.EPISODE_STILL -> !backdrop.isNullOrBlank()
            else -> false
        }
    }
}
