package app.lunatv.player.data

import app.lunatv.core.GuideChannelNames
import java.util.Locale

/** Immutable per-generation alias lookup; empty value means ambiguous. */
internal class EpgAliasIndex(rows: List<EpgChannelNameRow>) {
    private val ids = HashSet<String>()
    private val folded = HashMap<String, String>()
    private val textualIds = HashMap<String, String>()
    private val strict = HashMap<String, String>()
    private val rawNames = HashMap<String, String>()
    private val quality = HashMap<String, String>()
    private val relaxed = HashMap<String, String>()
    private fun add(map: MutableMap<String, String>, key: String, id: String) {
        if (key.isEmpty()) return
        val previous = map[key]
        if (previous == null) map[key] = id
        else if (previous != id) map[key] = ""
    }
    init {
        for (row in rows) {
            val id = row.channelId
            ids.add(id)
            add(folded, id.lowercase(Locale.ROOT), id)
            GuideChannelNames.textualId(id)?.let { add(textualIds, it, id) }
            GuideChannelNames.textualId(row.label)?.let { add(textualIds, it, id) }
            val label = row.label
            if (row.normalized.isEmpty()) add(rawNames, GuideChannelNames.normalize(label), id)
            else add(strict, row.normalized, id)
            GuideChannelNames.qualityKeys(label, playlist = false).forEach { add(quality, it, id) }
            GuideChannelNames.relaxedKeys(label, playlist = false).forEach { add(relaxed, it, id) }
        }
    }
    fun contains(id: String) = id in ids
    fun folded(id: String) = folded[id.lowercase(Locale.ROOT)]?.takeIf { it.isNotEmpty() }
    private fun lookup(map: Map<String, String>, keys: Iterable<String>, kind: EpgMatchKind): EpgMatch {
        var found: String? = null
        for (key in keys) {
            val id = map[key] ?: continue
            if (id.isEmpty() || found != null && found != id) return EpgMatch(null, EpgMatchKind.AMBIGUOUS)
            found = id
        }
        return EpgMatch(found, if (found != null) kind else EpgMatchKind.MISSING)
    }
    fun identifier(id: String): EpgMatch {
        val key = GuideChannelNames.textualId(id) ?: return EpgMatch(null, EpgMatchKind.MISSING)
        return lookup(textualIds, listOf(key), EpgMatchKind.ID_ALIAS)
    }
    fun names(names: List<String>): EpgMatch {
        val normalized = names.map(GuideChannelNames::normalize)
        val result = lookup(strict, normalized, EpgMatchKind.NAME)
        if (result.kind != EpgMatchKind.MISSING) return result
        val raw = lookup(rawNames, normalized, EpgMatchKind.NAME)
        if (raw.kind != EpgMatchKind.MISSING) return raw
        val sameQuality = lookup(quality, names.flatMap { GuideChannelNames.qualityKeys(it) }, EpgMatchKind.RELAXED)
        if (sameQuality.kind != EpgMatchKind.MISSING) return sameQuality
        return lookup(relaxed, names.flatMap { GuideChannelNames.relaxedKeys(it) }, EpgMatchKind.RELAXED)
    }
}
