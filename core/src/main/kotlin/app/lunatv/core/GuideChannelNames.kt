package app.lunatv.core

import java.text.Normalizer
import java.util.Locale

/** Conservative exact normalized match. Keep language, region, HD and time-shift
 * suffixes; do not guess between two channels sharing a display name. */
object GuideChannelNames {
    private val separators = Regex("[^\\p{L}\\p{N}+]+")
    private val quality = Regex("(?:\\s+(?:hd|fhd|uhd|sd|4k|8k|hevc|h264|h265|1080p|720p|2160p))+$")
    private val prefix = Regex("^\\s*(?:\\[[a-zA-Z]{2,3}\\]|[a-zA-Z]{2,3}\\s*[:|])\\s*")
    private val shift = Regex("[-+]\\s*\\d")
    fun normalize(value: String): String = Normalizer.normalize(value.takeIf { it.length <= 512 }.orEmpty(), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(separators, " ").trim()

    /** Unique aliases only. Keep numeric, language, region and time-shift variants.
     * Remove explicit provider prefix tags only on the playlist side.
     */
    fun relaxedKeys(value: String, playlist: Boolean = true): List<String> {
        val normal = normalize(value)
        if (normal.isEmpty() || shift.containsMatchIn(value)) return emptyList()
        val forms = if (playlist) listOf(normal, normalize(value.replaceFirst(prefix, ""))) else listOf(normal)
        return forms.flatMap { form -> listOf(form, form.replace(quality, "").trim()) }
            .map { it.replace(" ", "") }.filter { it.length >= 2 }.distinct()
    }
    fun searchHint(value: String): String = normalize(value.replaceFirst(prefix, "")).replace(quality, "").trim()
}
class XmltvChannel(val id: String, val names: List<String>) {
    override fun toString() = "XmltvChannel(redacted)"
}
