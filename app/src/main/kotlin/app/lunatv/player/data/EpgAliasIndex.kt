package app.lunatv.player.data

import app.lunatv.core.GuideChannelNames
import java.util.Locale

/** Immutable per-generation lookup. Earlier feeds win within a matching tier;
 * competing IDs inside the winning feed remain ambiguous. */
internal class EpgAliasIndex(rows: List<EpgChannelNameRow>) {
    private val ids = HashSet<String>()
    private val folded = HashMap<String, Candidate>()
    private val textualIds = HashMap<String, Candidate>()
    private val strict = HashMap<String, Candidate>()
    private val rawNames = HashMap<String, Candidate>()
    private val quality = HashMap<String, Candidate>()
    private val relaxed = HashMap<String, Candidate>()
    private data class Candidate(val priority: Int, val id: String?)
    private fun add(map: MutableMap<String, Candidate>, key: String, id: String, priority: Int) {
        if (key.isEmpty()) return
        val previous = map[key]
        if (previous == null || priority < previous.priority) map[key] = Candidate(priority, id)
        else if (priority == previous.priority && previous.id != id) map[key] = Candidate(priority, null)
    }
    init {
        for (row in rows) {
            val id = row.channelId
            ids.add(id)
            // Legacy rows have unknown provenance; do not guess their relative priority.
            val priority = row.feedPriority ?: 0
            add(folded, id.lowercase(Locale.ROOT), id, priority)
            GuideChannelNames.textualId(id)?.let { add(textualIds, it, id, priority) }
            GuideChannelNames.textualId(row.label)?.let { add(textualIds, it, id, priority) }
            val label = row.label
            if (row.normalized.isEmpty()) add(rawNames, GuideChannelNames.normalize(label), id, priority)
            else add(strict, row.normalized, id, priority)
            GuideChannelNames.qualityKeys(label, playlist = false).forEach { add(quality, it, id, priority) }
            GuideChannelNames.relaxedKeys(label, playlist = false).forEach { add(relaxed, it, id, priority) }
        }
    }
    fun contains(id: String) = id in ids
    fun folded(id: String) = folded[id.lowercase(Locale.ROOT)]?.id
    private fun lookup(map: Map<String, Candidate>, keys: Iterable<String>, kind: EpgMatchKind): EpgMatch {
        var found: Candidate? = null
        for (key in keys) {
            val candidate = map[key] ?: continue
            val previous = found
            if (previous == null || candidate.priority < previous.priority) found = candidate
            else if (candidate.priority == previous.priority && candidate.id != previous.id)
                found = Candidate(candidate.priority, null)
        }
        return when {
            found == null -> EpgMatch(null, EpgMatchKind.MISSING)
            found.id == null -> EpgMatch(null, EpgMatchKind.AMBIGUOUS)
            else -> EpgMatch(found.id, kind)
        }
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
        val withoutOrig = names.flatMap(GuideChannelNames::origFallbackKeys)
        val original = lookup(strict, withoutOrig, EpgMatchKind.RELAXED)
        if (original.kind != EpgMatchKind.MISSING) return original
        val originalRaw = lookup(rawNames, withoutOrig, EpgMatchKind.RELAXED)
        if (originalRaw.kind != EpgMatchKind.MISSING) return originalRaw
        val sameQuality = lookup(quality, names.flatMap { GuideChannelNames.qualityKeys(it) }, EpgMatchKind.RELAXED)
        if (sameQuality.kind != EpgMatchKind.MISSING) return sameQuality
        return lookup(relaxed, names.flatMap { GuideChannelNames.relaxedKeys(it) }, EpgMatchKind.RELAXED)
    }
}
