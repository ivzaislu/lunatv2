package app.lunatv.core

import com.google.gson.JsonObject
import java.util.Locale

/** Observed flicks/flick protocol, not a generic assertion about all multistreams. */
internal enum class VPortalCategoryRole { MOVIES, SERIES, MIXED, UNKNOWN }
internal object VPortalKinds {
    private val suffix = Regex("""(?iu)^(.+?)\.\s*сезон\s+(\d{1,5})\.?\s*$""")
    private val numberedPart = Regex("""(?iu)\b(?:сезон|season|staffel|серия|эпизод|episode|folge)\s*[:._-]?\s*\d+\b|\bS\d+E\d+\b""")
    private fun partTitle(title: String) = numberedPart.containsMatchIn(title)
    private fun partFields(row: JsonObject): Boolean =
        listOf("season", "season_number", "episode", "episode_number").any {
            text(row, it)?.toIntOrNull()?.let { n -> n in 1..100_000 } == true
        }
    private fun explicitPart(row: JsonObject): Boolean =
        partFields(row) || route(row)?.let(::partFields) == true ||
            text(row, "title")?.let(::partTitle) == true
    data class SeasonTitle(val base: String, val number: Int)
    fun text(row: JsonObject, key: String): String? =
        row.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
    fun route(row: JsonObject) = row.get("request")?.takeIf { it.isJsonObject }?.asJsonObject
    fun normalized(title: String) = title.trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)
    fun season(title: String): SeasonTitle? {
        val match = suffix.matchEntire(title.trim()) ?: return null
        val base = match.groupValues[1].trim().takeIf { it.length in 1..256 } ?: return null
        val n = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..99999 } ?: return null
        return SeasonTitle(base, n)
    }
    fun numbered(row: JsonObject): SeasonTitle? =
        if (text(row, "type") == "multistream" && route(row)?.let { text(it, "cmd") } == "flick")
            text(row, "title")?.let(::season) else null
    fun groupId(base: String) = PlaylistIdentity.digest("vportal.series.seasons.v1", normalized(base))
    fun role(title: String, route: JsonObject): VPortalCategoryRole {
        if (text(route, "cmd") != "flicks") return VPortalCategoryRole.UNKNOWN
        return when (normalized(title)) {
            "фильмы", "3d" -> VPortalCategoryRole.MOVIES
            "сериалы", "сериалы турции", "мультсериалы" -> VPortalCategoryRole.SERIES
            "мультфильмы", "телепередачи", "аниме", "спорт", "с наступающим!" -> VPortalCategoryRole.MIXED
            else -> VPortalCategoryRole.UNKNOWN
        }
    }
    // A dedicated series category is evidence for an unnumbered series.
    // In a mixed category an unnumbered flick container is provisional movie,
    // never a confident series solely because it is multistream.
    fun kind(row: JsonObject, role: VPortalCategoryRole): MediaKind? {
        return when (text(row, "type")) {
            "stream" -> MediaKind.MOVIE
            "multistream" -> when {
                numbered(row) != null -> MediaKind.SERIES
                route(row)?.let { text(it, "cmd") } != "flick" -> MediaKind.SERIES // other supported protocol fixtures
                role == VPortalCategoryRole.SERIES -> MediaKind.SERIES
                role == VPortalCategoryRole.MOVIES || role == VPortalCategoryRole.MIXED -> MediaKind.MOVIE
                else -> null
            }
            else -> null
        }
    }
    /** The actual child structure, when requested for an ambiguous search result. */
    fun detailKind(data: JsonObject, title: String, request: JsonObject? = null): MediaKind? {
        if (text(data, "type") == "stream") return MediaKind.MOVIE
        if (text(data, "type") != "multistream") return null
        val items = data.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val rows = items.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
        if (rows.size != items.size() || rows.any { text(it, "type") == "next" } ||
            listOf("has_more", "hasMore", "truncated").any { text(data, it) in setOf("true", "1") }) return null
        val declared = listOf("count", "total", "total_items", "total_count")
            .filter(data::has).map { text(data, it)?.toLongOrNull() }
        if (declared.any { it == null || it != rows.size.toLong() }) return null
        val streams = rows.filter { text(it, "type") == "stream" }
        // Explicit season/episode evidence wins even for a single child.
        if (partTitle(title) || explicitPart(data) || request?.let(::partFields) == true ||
            rows.any(::explicitPart)) return MediaKind.SERIES
        // A complete container of one playable stream is a movie even when
        // the portal uses a different child title (e.g. the release label).
        if (streams.size == 1 && rows.size == 1) return MediaKind.MOVIE
        return null
    }
}

internal fun isGroupedVPortalSeries(item: VodItem): Boolean =
    item.key.kind == MediaKind.SERIES && item.key.mediaId == VPortalKinds.groupId(item.providerTitle)
