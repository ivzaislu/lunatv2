package app.lunatv.core

import java.text.Normalizer
import java.util.Locale

/** Conservative exact normalized match. Keep language, region, HD and time-shift
 * suffixes; do not guess between two channels sharing a display name. */
object GuideChannelNames {
    private val separators = Regex("[^\\p{L}\\p{N}+]+")
    private val quality = Regex("(?:\\s+(?:hd|fhd|uhd|sd|4k|8k|hevc|h264|h265|1080p|720p|2160p))+(?:\\s+orig)?$")
    private val orig = Regex("\\s+orig$")
    /** Only a separate trailing provider tag, never part of a channel name.
     * Keep strict matching first; do not strip language, region or shift. */
    fun origFallbackKeys(value: String): List<String> {
        if (shift.containsMatchIn(value)) return emptyList()
        return forms(value, playlist = true).mapNotNull { form ->
            val suffix = orig.find(form) ?: return@mapNotNull null
            form.substring(0, suffix.range.first).trim().takeIf { it.length >= 2 }
        }.distinct()
    }
    private val hd = setOf("hd", "fhd", "1080p", "720p")
    private val uhd = setOf("uhd", "4k", "2160p")
    private fun forms(value: String, playlist: Boolean): List<String> {
        val normal = normalize(value)
        if (normal.isEmpty() || shift.containsMatchIn(value)) return emptyList()
        return if (playlist) listOf(normal, normalize(value.replaceFirst(prefix, ""))).distinct() else listOf(normal)
    }
    /** Match technical quality variants before discarding quality altogether.
     * E.g. First FHD prefers First HD over First SD, while First +2 stays distinct.
     */
    fun qualityKeys(value: String, playlist: Boolean = true): List<String> =
        forms(value, playlist).mapNotNull { form ->
            val suffix = quality.find(form) ?: return@mapNotNull null
            val base = form.substring(0, suffix.range.first).replace(" ", "")
            if (base.length < 2) return@mapNotNull null
            val tokens = suffix.value.trim().split(" ")
            val group = when {
                "8k" in tokens -> "8k"
                tokens.any { it in uhd } -> "uhd"
                tokens.any { it in hd } -> "hd"
                "sd" in tokens -> "sd"
                else -> return@mapNotNull null
            }
            "$base:$group"
        }.distinct()
    private val prefix = Regex("^\\s*(?:\\[[a-zA-Z]{2,3}\\]|[a-zA-Z]{2,3}\\s*[:|])\\s*")
    private val shift = Regex("[-+]\\s*\\d")
    fun normalize(value: String): String = Normalizer.normalize(value.takeIf { it.length <= 512 }.orEmpty(), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(separators, " ").trim()

    /** Unique aliases only. Keep numeric, language, region and time-shift variants.
     * Remove explicit provider prefix tags only on the playlist side.
     */
    fun relaxedKeys(value: String, playlist: Boolean = true): List<String> {
        val originals = forms(value, playlist)
        val variants = if (playlist) originals + origFallbackKeys(value) else originals
        return variants.flatMap { form -> listOf(form, form.replace(quality, "").trim()) }
            .map { it.replace(" ", "") }.filter { it.length >= 2 }.distinct()
    }
    /** Textual provider ID, never a numeric opaque ID, URL or signed token.
     * Preserve letters, digits, country tags, plus and minus; vary separators only. */
    fun textualId(value: String): String? {
        val raw = value.trim()
        if (raw.length !in 2..160 || raw.count { it.isLetter() } < 2 ||
            raw.any { !it.isLetterOrDigit() && it !in " ._+-" }) return null
        if (raw.equals("null", true) || raw.equals("none", true) || raw.equals("unknown", true)) return null
        return Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .filter { it !in " ._" }.takeIf { it.isNotEmpty() }
    }
    /** Indexed SQL fallback: finite exact normalized name variants, not a scan
     * of the entire guide. Keep region/language/numeric/time-shift suffixes.
     * Technical quality groups are preferred before the bare name. */
    fun indexedFallbackTiers(names: List<String>): List<List<String>> {
        val original = names.flatMap(::origFallbackKeys).distinct()
        val forms = names.flatMap { forms(it, playlist = true) }.distinct()
        val clean = (forms + original).map { it.replace(orig, "").trim() }.distinct()
        val prefixes = clean.filter { it !in names.map(::normalize) && it !in original }
        val same = mutableListOf<String>()
        val bare = mutableListOf<String>()
        val other = mutableListOf<String>()
        val variants = listOf("hd", "fhd", "1080p", "720p", "uhd", "4k", "2160p", "sd", "8k")
        for (form in clean) {
            val base = form.replace(quality, "").trim()
            if (base.length < 2) continue
            val group = qualityKeys(form, playlist = false).firstOrNull()?.substringAfterLast(':')
            fun qualityGroup(token: String) = when (token) {
                in hd -> "hd"
                in uhd -> "uhd"
                else -> token
            }
            if (group != null) {
                same += variants.filter { qualityGroup(it) == group }.map { "$base $it" }
                bare += base
                other += variants.filter { qualityGroup(it) != group }.map { "$base $it" }
            } else {
                other += variants.map { "$base $it" }
            }
        }
        return listOf(original, prefixes, same, bare, other)
            .map { it.filter(String::isNotBlank).distinct().take(128) }.filter { it.isNotEmpty() }
    }
    fun searchHint(value: String): String = normalize(value.replaceFirst(prefix, "")).replace(orig, "").replace(quality, "").trim()
}
class XmltvChannel(val id: String, val names: List<String>, val icon: String? = null) {
    override fun toString() = "XmltvChannel(redacted)"
}
