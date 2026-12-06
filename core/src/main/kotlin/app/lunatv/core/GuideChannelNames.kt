package app.lunatv.core

import java.text.Normalizer
import java.util.Locale

/** Conservative exact normalized match. Keep language, region, HD and time-shift
 * suffixes; do not guess between two channels sharing a display name. */
object GuideChannelNames {
    fun normalize(value: String): String = Normalizer.normalize(value.takeIf { it.length <= 512 }.orEmpty(), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}+]+"), " ").trim()
}
class XmltvChannel(val id: String, val names: List<String>) {
    override fun toString() = "XmltvChannel(redacted)"
}
