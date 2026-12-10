package app.lunatv.core

import com.google.gson.JsonObject

/** Only descriptive, explicitly named fields. Category/page metadata must not
 * supply the identity or year used for TMDB title matching. */
internal fun vportalMetadata(api: VPortalApi, row: JsonObject, page: JsonObject, kind: MediaKind): VodMetadata {
    fun JsonObject.text(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
    fun list(name: String) = row.text(name)?.take(1000)?.split(',')?.map { it.trim() }
        ?.filter(String::isNotEmpty)?.take(40).orEmpty()
    val poster = listOf("img","imglr","image","poster","icon").firstNotNullOfOrNull { row.text(it) }
        ?: page.text("img") ?: page.text("imglr")
    val tmdb = row.text("tmdb_id")?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
    val imdb = row.text("imdb_id")?.takeIf { it.matches(Regex("tt[0-9]{7,10}")) }
    val ids = if (kind in setOf(MediaKind.MOVIE, MediaKind.SERIES) && (tmdb != null || imdb != null))
        ExternalMediaIds(if (kind == MediaKind.MOVIE) MetadataKind.MOVIE else MetadataKind.TV, tmdb, imdb)
        else null
    return VodMetadata(originalTitle = row.text("original_title")?.take(512),
        overview = (row.text("description") ?: page.text("description"))?.take(16_384),
        year = row.text("year")?.toIntOrNull()?.takeIf { it in 1800..2199 },
        runtimeMinutes = row.text("runtime_minutes")?.toIntOrNull()?.takeIf { it in 1..1440 },
        poster = api.artworkUrl(poster), rating = row.text("rating")?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 },
        genres = list("genre"), cast = list("actors"), directors = list("director"), externalIds = ids)
}
