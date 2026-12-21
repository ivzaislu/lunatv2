package app.lunatv.player.data

import app.lunatv.core.*
import org.json.JSONObject
import org.json.JSONArray

/** V1 retains exact legacy lookup hints. V2 stores bounded descriptive
 * metadata in the same row, without a schema migration or playback routes. */
private const val PREFIX = "\u001eLUNA_VOD1:"
private const val V2 = "\u001eLUNA_VOD2:"
private val HASH = Regex("[0-9a-f]{64}")
private val EPISODE = Regex("[0-9a-f]{64}:[1-9][0-9]{0,5}:[0-9a-f]{64}")
private fun supported(key: LibraryKey) = when (key.kind) {
    MediaKind.MOVIE, MediaKind.SERIES -> HASH.matches(key.mediaId)
    MediaKind.EPISODE -> EPISODE.matches(key.mediaId)
    else -> false
}
private fun hint(value: String?) = value?.takeIf {
    it.length in 1..512 && it.none(Char::isISOControl) && !it.contains("://")
}
private fun group(value: String?) = value?.takeIf(HASH::matches)
private fun parent(value: String?) = value?.takeIf {
    it.length in 1..8192 && it.none(Char::isISOControl) && !it.contains("://")
}
internal fun LibraryItem.withLookupFrom(old: LibraryItem?): LibraryItem {
    if (old == null || old.key != key || key.kind == MediaKind.LIVE) return this
    return copy(lookupTitle = if (supported(key)) hint(lookupTitle) ?: hint(old.lookupTitle) else null,
        lookupCategoryId = if (supported(key)) group(lookupCategoryId) ?: group(old.lookupCategoryId) else null,
        metadata = LibraryMetadataPolicy.merge(old.metadata, metadata),
        parentSeriesId = parent(parentSeriesId) ?: parent(old.parentSeriesId),
        season = season ?: old.season, episode = episode ?: old.episode,
        episodeVariant = episodeVariant ?: old.episodeVariant,
        posterCacheKey = group(old.posterCacheKey) ?: group(posterCacheKey),
        backdropCacheKey = group(old.backdropCacheKey) ?: group(backdropCacheKey))
}

private fun VodMetadata.json() = JSONObject().apply {
    put("title", title); put("original", originalTitle); put("overview", overview)
    put("year", year); put("runtime", runtimeMinutes); put("poster", poster); put("backdrop", backdrop)
    put("genres", JSONArray(genres)); put("rating", rating); put("cast", JSONArray(cast))
    put("directors", JSONArray(directors)); put("trailer", trailerYoutubeId)
    externalIds?.let { put("ids", JSONObject().put("kind", it.kind.name).put("tmdb", it.tmdbId).put("imdb", it.imdbId)) }
}
private fun JSONObject.string(key: String) = optString(key, "").takeIf { it.isNotBlank() && it != "null" }
private fun JSONObject.int(key: String) = if (isNull(key)) null else optInt(key, -1).takeIf { it >= 0 }
private fun JSONObject.names(key: String): List<String> = optJSONArray(key)?.let { array ->
    (0 until minOf(array.length(), 24)).mapNotNull { array.optString(it, "").takeIf(String::isNotBlank) }
}.orEmpty()
private fun JSONObject.metadata(): VodMetadata? {
    val ids = optJSONObject("ids")?.let { obj ->
        runCatching { ExternalMediaIds(MetadataKind.valueOf(obj.getString("kind")),
            obj.optLong("tmdb", 0).takeIf { it > 0 }, obj.string("imdb")) }.getOrNull()
    }
    return LibraryMetadataPolicy.safe(VodMetadata(string("title"), string("original"), string("overview"),
        int("year"), int("runtime"), string("poster"), string("backdrop"), names("genres"),
        optDouble("rating", Double.NaN).takeIf { it.isFinite() }, names("cast"), ids,
        names("directors"), string("trailer")))
}
internal fun encodeLibraryTitle(item: LibraryItem): String {
    val title = item.title.take(512).filterNot(Char::isISOControl)
    if (item.key.kind == MediaKind.LIVE) return title
    val lookup = hint(item.lookupTitle).takeIf { supported(item.key) }
    val category = group(item.lookupCategoryId).takeIf { supported(item.key) }
    val metadata = LibraryMetadataPolicy.safe(item.metadata)
    val parent = parent(item.parentSeriesId).takeIf { item.key.kind == MediaKind.EPISODE }
    val posterKey = group(item.posterCacheKey)
    val backdropKey = group(item.backdropCacheKey)
    val extended = metadata != null || parent != null || item.season != null || item.episode != null ||
        item.episodeVariant != null || posterKey != null || backdropKey != null
    if (!extended && lookup == null && category == null) return title
    return (if (extended) V2 else PREFIX) + JSONObject().put("title", title).apply {
        lookup?.let { put("lookup", it) }; category?.let { put("category", it) }
        if (extended) {
            metadata?.let { put("metadata", it.json()) }
            parent?.let { put("parent", it) }
            item.season?.let { put("season", it) }; item.episode?.let { put("episode", it) }
            item.episodeVariant?.let { put("variant", it) }
            posterKey?.let { put("posterKey", it) }; backdropKey?.let { put("backdropKey", it) }
        }
    }.toString()
}
internal fun decodeLibraryTitle(key: LibraryKey, raw: String): LibraryItem {
    val v2 = key.kind != MediaKind.LIVE && raw.startsWith(V2)
    if (!v2 && (!supported(key) || !raw.startsWith(PREFIX))) return LibraryItem(key, raw)
    return runCatching {
        require(raw.length <= if (v2) 65536 else 8192)
        val data = JSONObject(raw.removePrefix(if (v2) V2 else PREFIX))
        LibraryItem(key, data.getString("title").take(512).filterNot(Char::isISOControl),
            hint(data.string("lookup")).takeIf { supported(key) }, group(data.string("category")).takeIf { supported(key) },
            if (v2) data.optJSONObject("metadata")?.metadata() else null,
            if (v2 && key.kind == MediaKind.EPISODE) parent(data.string("parent")) else null,
            if (v2) data.int("season") else null, if (v2) data.int("episode") else null,
            if (v2) data.int("variant") else null,
            if (v2) group(data.string("posterKey")) else null,
            if (v2) group(data.string("backdropKey")) else null)
    }.getOrElse { LibraryItem(key, "") }
}
