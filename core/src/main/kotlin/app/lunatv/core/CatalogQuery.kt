package app.lunatv.core

import java.util.Locale

enum class CatalogOrder { SOURCE, TITLE_ASC, TITLE_DESC }
enum class VodOrder { SOURCE, TITLE_ASC, TITLE_DESC, YEAR_DESC, RATING_DESC }

data class CatalogQuery(val text: String = "", val order: CatalogOrder = CatalogOrder.SOURCE) {
    init { require(text.length <= 120 && text.none { it.isISOControl() }) }
    override fun toString() = "CatalogQuery(redacted)"
}

data class VodQuery(val text: String = "", val order: VodOrder = VodOrder.SOURCE, val year: Int? = null) {
    init {
        require(text.length <= 120 && text.none { it.isISOControl() })
        require(year == null || year in 1800..2200)
    }
    override fun toString() = "VodQuery(redacted)"
}

object CatalogQueryPolicy {
    fun normalize(text: String): String = text.trim().lowercase(Locale.ROOT)

    fun matches(text: String, vararg fields: String?): Boolean {
        val query = normalize(text)
        return query.isEmpty() || fields.any { field -> field != null && normalize(field).contains(query) }
    }

    /** Operates on a complete local result, never on a single server page.
     * Normalize query once and sort each title by one computed key, not once per comparison.
     * Titles are normalized at most once per row per pass (the number is only normalized
     * when the title does not already match), so a filter pass costs O(rows) normalizations
     * instead of up to 2x. Output is identical to the previous per-field normalization. */
    fun channels(rows: List<PlaylistListing>, query: CatalogQuery): List<PlaylistListing> {
        val text = normalize(query.text)
        if (query.order == CatalogOrder.SOURCE) {
            if (text.isEmpty()) return rows
            return rows.filter { row ->
                val title = normalize(row.title)
                title.contains(text) || row.number?.let { normalize(it).contains(text) } == true
            }
        }
        val decorated = rows.mapNotNull { row ->
            val title = normalize(row.title)
            if (text.isEmpty() || title.contains(text) || row.number?.let { normalize(it).contains(text) } == true)
                row to title else null
        }
        val sorted = if (query.order == CatalogOrder.TITLE_ASC) decorated.sortedBy { it.second }
            else decorated.sortedByDescending { it.second }
        return sorted.map { it.first }
    }

    fun vod(rows: List<VodItem>, query: VodQuery): List<VodItem> {
        val text = normalize(query.text)
        if (text.isEmpty() && query.year == null && query.order == VodOrder.SOURCE) return rows
        fun matchesRow(item: VodItem, title: String): Boolean =
            text.isEmpty() || title.contains(text) ||
                normalize(item.providerTitle).contains(text) ||
                item.enrichment?.originalTitle?.let { normalize(it).contains(text) } == true ||
                item.providerMetadata.originalTitle?.let { normalize(it).contains(text) } == true
        fun yearMatches(item: VodItem) = query.year == null || item.year == query.year
        if (query.order == VodOrder.TITLE_ASC || query.order == VodOrder.TITLE_DESC) {
            val keyed = rows.mapNotNull { item ->
                if (!yearMatches(item)) null else {
                    val title = normalize(item.title)
                    if (matchesRow(item, title)) item to title else null
                }
            }
            val sorted = if (query.order == VodOrder.TITLE_ASC) keyed.sortedBy { it.second }
                else keyed.sortedByDescending { it.second }
            return sorted.map { it.first }
        }
        val filtered = if (text.isEmpty() && query.year == null) rows else rows.filter {
            yearMatches(it) && (text.isEmpty() || matchesRow(it, normalize(it.title)))
        }
        return when (query.order) {
            VodOrder.SOURCE -> filtered
            VodOrder.YEAR_DESC -> filtered.sortedByDescending { it.year ?: Int.MIN_VALUE }
            VodOrder.RATING_DESC -> filtered.sortedByDescending { it.rating?.takeIf { r -> r.isFinite() && r in 0.0..10.0 } ?: -1.0 }
            else -> error("Title ordering handled above")
        }
    }
}
