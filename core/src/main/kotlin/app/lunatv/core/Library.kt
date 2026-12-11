package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Source-scoped stable identity, never a playback URL or ordinal. */
data class LibraryKey(val sourceId: String, val kind: MediaKind, val mediaId: String) {
    init {
        require(sourceId.isNotBlank() && sourceId.length <= 256 && sourceId.none { it.isISOControl() })
        require(mediaId.isNotBlank() && mediaId.length <= 8192 && mediaId.none { it.isISOControl() })
    }
    val digest get() = PlaylistIdentity.digest("library.v1", sourceId, kind.name, mediaId)
    override fun toString() = "LibraryKey(redacted)"
    companion object {
        fun live(row: PlaylistListing) = LibraryKey(row.ref.sourceId, MediaKind.LIVE, row.ref.stableId)
        fun vod(key: VodKey) = LibraryKey(key.sourceId, key.kind, key.mediaId)
    }
}
/** Optional descriptive search hints, never commands, playback URLs or credentials. */
data class LibraryItem(val key: LibraryKey, val title: String,
                       val lookupTitle: String? = null, val lookupCategoryId: String? = null,
                       val metadata: VodMetadata? = null, val parentSeriesId: String? = null,
                       val season: Int? = null, val episode: Int? = null, val episodeVariant: Int? = null,
                       val posterCacheKey: String? = null, val backdropCacheKey: String? = null) {
    override fun toString() = "LibraryItem(redacted)"
    companion object {
        fun vod(item: VodItem): LibraryItem {
            val key = LibraryKey.vod(item.key)
            val routed = item.providerRoute != null
            val hint = (if (key.kind == MediaKind.EPISODE) item.parentSeriesTitle else item.providerTitle)
                ?.takeIf { routed && it.length in 1..512 && it.none(Char::isISOControl) && !it.contains("://") }
            val category = item.categoryId?.takeIf { routed && it.matches(Regex("[0-9a-f]{64}")) }
            return LibraryItem(key, if (routed) item.providerTitle else item.title, hint, category,
                LibraryMetadataPolicy.merge(item.enrichment, item.providerMetadata),
                item.parentSeriesId?.takeIf { key.kind == MediaKind.EPISODE && it.length in 1..8192 &&
                    it.none(Char::isISOControl) && !it.contains("://") },
                item.season?.takeIf { it >= 0 }, item.episode?.takeIf { it >= 0 },
                item.episodeVariant?.takeIf { it > 0 },
                LibraryMetadataPolicy.artworkKey(key, item.poster, LibraryMetadataPolicy.POSTER_SIDE),
                LibraryMetadataPolicy.artworkKey(key, item.backdrop, LibraryMetadataPolicy.BACKDROP_SIDE))
        }
    }
}
/** Bounded description only. Never persist provider routing, signed artwork
 * URLs or arbitrary provider URL paths that could contain credentials.
 * Public TMDB image paths are sufficient to reuse the existing artwork cache. */
object LibraryMetadataPolicy {
    const val POSTER_SIDE = 384
    const val BACKDROP_SIDE = 1024
    fun artworkKey(key: LibraryKey, raw: String?, side: Int): String? =
        ArtworkPolicy.url(raw)?.let { ArtworkPolicy.cacheKey("vod:${key.sourceId}", it, side) }

    private fun text(value: String?, max: Int): String? =
        value?.take(max)?.filterNot { it.isISOControl() && it != '\n' }
            ?.trim()?.takeIf { it.isNotBlank() }
    private fun names(values: List<String>, count: Int) = values.take(count).mapNotNull { text(it, 128) }
    private fun art(value: String?): String? = ArtworkPolicy.url(value)?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps && it.host == "image.tmdb.org" && it.query == null &&
            it.encodedPath.matches(Regex("/t/p/(?:original|[wh][0-9]{2,4})/[A-Za-z0-9._-]{1,256}")) }
        ?.toString()
    fun safe(value: VodMetadata?): VodMetadata? {
        val m = value ?: return null
        val ids = m.externalIds?.let { id ->
            ExternalMediaIds(id.kind, id.tmdbId?.takeIf { it in 1..Int.MAX_VALUE.toLong() },
                id.imdbId?.takeIf { it.matches(Regex("tt[0-9]{5,12}")) })
        }?.takeIf { it.tmdbId != null || it.imdbId != null }
        return VodMetadata(text(m.title, 512), text(m.originalTitle, 512), text(m.overview, 4096),
            m.year?.takeIf { it in 1800..2200 }, m.runtimeMinutes?.takeIf { it in 1..100000 },
            art(m.poster), art(m.backdrop), names(m.genres, 12),
            m.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }, names(m.cast, 24), ids,
            names(m.directors, 12), m.trailerYoutubeId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) })
            .takeUnless { it == VodMetadata() }
    }
    fun merge(preferred: VodMetadata?, fallback: VodMetadata?): VodMetadata? {
        val a = safe(preferred) ?: return safe(fallback)
        val b = safe(fallback) ?: return a
        return VodMetadata(a.title ?: b.title, a.originalTitle ?: b.originalTitle,
            a.overview ?: b.overview, a.year ?: b.year, a.runtimeMinutes ?: b.runtimeMinutes,
            a.poster ?: b.poster, a.backdrop ?: b.backdrop, a.genres.ifEmpty { b.genres },
            a.rating ?: b.rating, a.cast.ifEmpty { b.cast }, a.externalIds ?: b.externalIds,
            a.directors.ifEmpty { b.directors }, a.trailerYoutubeId ?: b.trailerYoutubeId)
    }
}

data class WatchProgress(val positionMs: Long = 0, val durationMs: Long? = null, val completed: Boolean = false) {
    val resumeMs get() = if (!completed && durationMs != null && positionMs >= 10_000 &&
        positionMs < durationMs) positionMs else 0L
}
object HistoryPolicy {
    fun progress(kind: MediaKind, positionMs: Long, durationMs: Long?, seekable: Boolean, ended: Boolean): WatchProgress {
        if (kind != MediaKind.MOVIE && kind != MediaKind.EPISODE) return WatchProgress()
        val duration = durationMs?.takeIf { it > 0 }
        if (!seekable || duration == null) return WatchProgress(completed = ended)
        val position = positionMs.coerceIn(0, duration)
        return WatchProgress(position, duration, ended || position >= duration - minOf(60_000L, duration / 20))
    }
}
