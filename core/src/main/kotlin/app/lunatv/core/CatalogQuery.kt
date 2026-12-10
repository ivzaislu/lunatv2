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
     * Normalize query once and sort each title by one computed key, not once per comparison. */
    fun channels(rows: List<PlaylistListing>, query: CatalogQuery): List<PlaylistListing> {
        val text = normalize(query.text)
        if (query.order == CatalogOrder.SOURCE) {
            if (text.isEmpty()) return rows
            return rows.filter { normalize(it.title).contains(text) || it.number?.let { n -> normalize(n).contains(text) } == true }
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
        val filtered = rows.filter {
            matches(query.text, it.title, it.providerTitle, it.enrichment?.originalTitle, it.providerMetadata.originalTitle) &&
                (query.year == null || it.year == query.year)
        }
        return when (query.order) {
            VodOrder.SOURCE -> filtered
            VodOrder.TITLE_ASC -> filtered.sortedBy { normalize(it.title) }
            VodOrder.TITLE_DESC -> filtered.sortedByDescending { normalize(it.title) }
            VodOrder.YEAR_DESC -> filtered.sortedByDescending { it.year ?: Int.MIN_VALUE }
            VodOrder.RATING_DESC -> filtered.sortedByDescending { it.rating?.takeIf { r -> r.isFinite() && r in 0.0..10.0 } ?: -1.0 }
        }
    }
}
