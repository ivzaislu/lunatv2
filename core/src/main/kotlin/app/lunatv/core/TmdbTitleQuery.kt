package app.lunatv.core

import java.text.Normalizer
import java.util.Locale

/** Conservative fallback. A missing year, conflicting years or ambiguous search result
 * is not a match. Keep the original display title and playback identity untouched. */
internal data class TmdbTitleQuery(val title: String, val year: Int) {
    fun matches(localized: String?, original: String?, candidateYear: Int?): Boolean =
        candidateYear == year && listOfNotNull(localized, original).any { normalize(it) == normalize(title) }

    override fun toString() = "TmdbTitleQuery(redacted)"

    companion object {
        private val tag = Regex("""(?i)(?:\[(?:RU|DE|EN|UK|UA|RUS|GER|ENG|FHD|HD|UHD|4K|1080P|720P|2160P|HEVC|HDR)\]|\((?:RU|DE|EN|UK|UA|RUS|GER|ENG|FHD|HD|UHD|4K|1080P|720P|2160P|HEVC|HDR)\))""")
        // Accept compound provider tags only when followed by an explicit separator.
        // Never strip a number from the title itself (e.g. Blade Runner 2099).
        private const val marker = "(?:RU|DE|EN|UK|GB|US|UA|RUS|GER|ENG|FR|ES|IT|TR|GR|PL|NL|PT|BR|AR|IN|JP|KR|CN|FHD|HD|UHD|4K|8K|1080P|720P|2160P|HEVC|HDR)"
        private val prefix = Regex("""(?i)^$marker(?:\s*[-_/]\s*$marker)*\s*(?:[:|]\s*|\s+[-–—]\s+)""")
        private val regionSuffix = Regex("""(?i)\s*[\[(](?:US|GB|UK|DE|RU|UA|FR|ES|IT|TR|GR|PL|NL|PT|BR|CA|AU|IN|JP|KR|CN|MX|AT|CH|SE|NO|DK|FI|BE|MT|RO|BG|CZ|SK|HU)[\])]\s*$""")
        private val suffix = Regex("""(?i)\s+(?:FHD|UHD|4K|1080P|720P|2160P|HEVC|HDR)$""")
        private val yearSuffix = Regex("""\s*[\[(]((?:18|19|20|21)\d{2})[\])]\s*$""")
        private val plainYear = Regex("""\s+((?:18|19|20|21)\d{2})$""")
        private val spaces = Regex("""\s+""")
        private val secretLike = Regex("""(?i)://|www\.|[?=@\\]|[A-Za-z0-9_-]{32,}""")

        private fun normalize(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .replace(spaces, " ").trim()

        fun from(item: VodItem): TmdbTitleQuery? {
            val raw = item.providerMetadata.title?.takeIf { it.isNotBlank() } ?: item.providerTitle
            if (raw.length !in 1..512 || raw.any(Char::isISOControl) || secretLike.containsMatchIn(raw)) return null
            var title = raw.replace(tag, " ").trim()
            repeat(4) { title = title.replace(prefix, "").replace(suffix, "").replace(regionSuffix, "").trim() }
            val metadataYear = item.providerMetadata.year?.takeIf { it in 1800..2199 }
            val marked = yearSuffix.find(title)
            // A bare year can be a real title component; strip only with independent year metadata.
            val bare = if (marked == null && metadataYear != null)
                plainYear.find(title)?.takeIf { it.groupValues[1].toIntOrNull() == metadataYear } else null
            val date = marked ?: bare
            val embedded = date?.groupValues?.get(1)?.toIntOrNull()
            if (metadataYear != null && embedded != null && metadataYear != embedded) return null
            val year = metadataYear ?: embedded ?: return null
            if (date != null) title = title.removeRange(date.range).trim()
            repeat(4) { title = title.replace(prefix, "").replace(suffix, "").trim() }
            title = title.replace(spaces, " ").trim()
            if (title.length !in 1..160 || title.none(Char::isLetterOrDigit) ||
                secretLike.containsMatchIn(title)) return null
            return TmdbTitleQuery(title, year)
        }
    }
}
