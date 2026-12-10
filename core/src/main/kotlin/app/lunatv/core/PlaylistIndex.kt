package app.lunatv.core

import java.security.MessageDigest
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class PlaylistRef(val sourceId: String, val generation: String, val ordinal: Int, val stableId: String) {
    override fun toString() = "PlaylistRef(redacted)"
}
class PlaylistSeed(val ordinal: Int, val title: String, val group: String?, val number: String?,
                   val tvgId: String?, val streamKey: String) {
    override fun toString() = "PlaylistSeed(redacted)"
}
class PlaylistListing(val ref: PlaylistRef, val title: String, val number: String?, val groupId: String) {
    override fun toString() = "PlaylistListing(redacted)"
}
class PlaylistGroup(val id: String, val name: String, val count: Int) {
    override fun toString() = "PlaylistGroup(redacted)"
}

/** Length-delimited hashing; no URL/header value is kept in navigation or index metadata. */
object PlaylistIdentity {
    private class DigestScratch {
        val hash = MessageDigest.getInstance("SHA-256")
        val prefix = ByteArray(4)
        val output = ByteArray(32)
        val hex = CharArray(64)
        var busy = false
    }
    private val digestByThread = ThreadLocal<DigestScratch>()
    fun digest(vararg parts: String): String = digestParts(parts.asSequence())
    /** Same length-prefixed identity, without allocating a full array of IDs.
     * Each call owns its scratch if a lazy input invokes digest recursively. */
    fun digestParts(parts: Sequence<String>): String {
        val shared = digestByThread.get() ?: DigestScratch().also { digestByThread.set(it) }
        val scratch = if (shared.busy) DigestScratch() else shared
        scratch.busy = true
        try {
        val hash = scratch.hash
        hash.reset()
        parts.forEach { part ->
            val bytes = part.toByteArray(Charsets.UTF_8)
            val size = bytes.size
            scratch.prefix[0] = (size ushr 24).toByte()
            scratch.prefix[1] = (size ushr 16).toByte()
            scratch.prefix[2] = (size ushr 8).toByte()
            scratch.prefix[3] = size.toByte()
            hash.update(scratch.prefix)
            hash.update(bytes)
        }
        val alphabet = "0123456789abcdef"
        val bytes = scratch.output
        hash.digest(bytes, 0, bytes.size)
        return scratch.hex.also { chars ->
            bytes.forEachIndexed { i, byte ->
                val value = byte.toInt() and 255
                chars[i * 2] = alphabet[value ushr 4]
                chars[i * 2 + 1] = alphabet[value and 15]
            }
        }.concatToString()
        } finally { scratch.busy = false }
    }
    fun streamKey(url: String, headers: Map<String, String>): String {
        val canonical = headers.entries.map { it.key.lowercase(Locale.ROOT) to it.value }.sortedBy { it.first }
        return digest("stream.v1", url, *canonical.flatMap { listOf(it.first, it.second) }.toTypedArray())
    }
}

class PlaylistIndex private constructor(
    val sourceId: String, val generation: String, val groups: List<PlaylistGroup>,
    private val all: List<PlaylistListing>, private val grouped: Map<String, List<PlaylistListing>>
) {
    val count get() = all.size
    /** Approximate retained weight, including row/ref and collection overhead. */
    private val weight by lazy {
        all.sumOf { 256L + 2L * (it.title.length + (it.number?.length ?: 0) + it.ref.stableId.length) } +
            groups.sumOf { 256L + 2L * (it.name.length + it.id.length) }
    }
    fun estimatedBytes(): Long = weight
    fun snapshotRows(): List<PlaylistListing> = all
    fun find(stableId: String): PlaylistListing? = all.firstOrNull { it.ref.stableId == stableId }
    /** Source order retains increasing provider ordinals, also in filtered groups.
     * No extra full-catalogue position map. Aggregate order is not ordinal order. */
    fun positionOf(ref: PlaylistRef, groupId: String? = null): Int {
        val rows = if (groupId == null) all else grouped[groupId].orEmpty()
        if (sourceId.isEmpty()) return rows.indexOfFirst { it.ref === ref ||
            (it.ref.sourceId == ref.sourceId && it.ref.generation == ref.generation &&
                it.ref.ordinal == ref.ordinal && it.ref.stableId == ref.stableId) }
        if (sourceId != ref.sourceId || generation != ref.generation) return -1
        val position = rows.binarySearchBy(ref.ordinal) { it.ref.ordinal }
        return position.takeIf { it >= 0 && rows[it].ref.stableId == ref.stableId } ?: -1
    }
    fun rowAt(position: Int, groupId: String? = null): PlaylistListing? =
        (if (groupId == null) all else grouped[groupId].orEmpty()).getOrNull(position)
    fun filtered(groupId: String?, query: CatalogQuery): List<PlaylistListing> =
        CatalogQueryPolicy.channels(if (groupId == null) all else grouped[groupId].orEmpty(), query)
    fun count(groupId: String?) = if (groupId == null) all.size else grouped[groupId]?.size ?: 0
    fun page(groupId: String?, page: Int, size: Int = 50): List<PlaylistListing> {
        require(page >= 0 && size in 1..100)
        val rows = if (groupId == null) all else grouped[groupId].orEmpty()
        val start = page.toLong() * size
        if (start >= rows.size) return emptyList()
        return rows.subList(start.toInt(), minOf(rows.size, start.toInt() + size)).toList()
    }
    fun pageOf(groupId: String?, stableId: String, size: Int = 50): Int? {
        require(size in 1..100)
        val rows = if (groupId == null) all else grouped[groupId].orEmpty()
        return rows.indexOfFirst { it.ref.stableId == stableId }.takeIf { it >= 0 }?.div(size)
    }
    /** Preserve original refs/ordinals; only navigation visibility/order changes. */
    fun withGroups(policy: PlaylistGroupPolicy): PlaylistIndex {
        if (!policy.restrictsGroups && !policy.alphabetical && policy.hiddenChannels.isEmpty()) return this
        val visible = (if (policy.restrictsGroups) groups.filter { policy.visible(it.id, it.name) } else groups)
            .let { if (policy.alphabetical) it.map { row -> row to row.name.lowercase(Locale.ROOT) }
                .sortedBy { it.second }.map { it.first } else it }
        if (policy.hiddenChannels.isNotEmpty()) {
            val ids = visible.mapTo(HashSet()) { it.id }
            val rows = all.filter { it.groupId in ids && policy.channelVisible(it.ref.stableId) }
            val buckets = rows.groupBy { it.groupId }
            val counts = visible.mapNotNull { group ->
                buckets[group.id]?.size?.let { count ->
                    if (count == group.count) group else PlaylistGroup(group.id, group.name, count)
                }
            }
            return PlaylistIndex(sourceId, generation, counts, rows, buckets)
        }
        if (visible == groups) return this
        if (visible.size == groups.size) return PlaylistIndex(sourceId, generation, visible, all, grouped)
        val ids = visible.mapTo(HashSet()) { it.id }
        return PlaylistIndex(sourceId, generation, visible, all.filter { it.groupId in ids },
            grouped.filterKeys { it in ids })
    }

    companion object {
        /** Aggregate navigation only: retain original source/generation/ordinal/stableId on every ref.
         * Equal group names are merged without deduplicating channels from different sources. */
        fun combine(indexes: List<PlaylistIndex>, checkCanceled: () -> Unit = {}): PlaylistIndex {
            require(indexes.isNotEmpty() && indexes.map { it.sourceId }.distinct().size == indexes.size)
            require(indexes.sumOf { it.count.toLong() } in 0L..100_000L)
            val names = linkedMapOf<String, String>()
            val buckets = linkedMapOf<String, MutableList<PlaylistListing>>()
            val all = ArrayList<PlaylistListing>()
            for (index in indexes) {
                val groupNames = index.groups.associate { it.id to it.name }
                for (row in index.all) {
                    if (all.size % 128 == 0) checkCanceled()
                    val name = groupNames.getValue(row.groupId)
                    val group = names.getOrPut(name) { PlaylistIdentity.digest("group.all.v1", name) }
                    val merged = PlaylistListing(row.ref, row.title, row.number, group)
                    all.add(merged)
                    buckets.getOrPut(group) { arrayListOf() }.add(merged)
                }
            }
            val labels = names.entries.associate { it.value to it.key }
            return PlaylistIndex("", PlaylistIdentity.digest("catalog.all.v1",
                *indexes.flatMap { listOf(it.sourceId, it.generation) }.toTypedArray()),
                buckets.map { (id, rows) -> PlaylistGroup(id, labels.getValue(id), rows.size) }, all, buckets)
        }

        /** Restore an immutable, complete source index (never an aggregate or filtered index).
         * Persisted IDs retain exactly the same identity as the original builder. */
        fun restore(sourceId: String, generation: String, groups: List<PlaylistGroup>,
                    rows: List<PlaylistListing>): PlaylistIndex {
            require(rows.size in 1..100_000 && groups.size in 1..rows.size)
            val groupById = groups.associateBy { it.id }
            require(groupById.size == groups.size)
            require(groups.all { it.id == PlaylistIdentity.digest("group.v1", sourceId, it.name) && it.count > 0 })
            val buckets = linkedMapOf<String, MutableList<PlaylistListing>>()
            rows.forEachIndexed { ordinal, row ->
                require(row.ref.sourceId == sourceId && row.ref.generation == generation &&
                    row.ref.ordinal == ordinal && row.groupId in groupById &&
                    row.ref.stableId.length == 64 && row.ref.stableId.all { it in '0'..'9' || it in 'a'..'f' })
                buckets.getOrPut(row.groupId) { arrayListOf() }.add(row)
            }
            require(groups.all { buckets[it.id]?.size == it.count })
            return PlaylistIndex(sourceId, generation, groups.toList(), rows.toList(), buckets)
        }

        fun build(sourceId: String, generation: String, seeds: List<PlaylistSeed>, checkCanceled: () -> Unit = {}): PlaylistIndex {
            require(seeds.size in 1..100_000 && seeds.withIndex().all { it.index == it.value.ordinal })
            val bases = seeds.mapIndexed { i, seed ->
                if (i % 128 == 0) checkCanceled()
                seed.tvgId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    PlaylistIdentity.digest("tvg.v1", sourceId, it)
                } ?: PlaylistIdentity.digest("url.v1", sourceId, seed.streamKey)
            }
            val frequencies = bases.groupingBy { it }.eachCount()
            val occurrences = HashMap<String, Int>()
            val buckets = linkedMapOf<String, MutableList<PlaylistListing>>()
            val names = HashMap<String, String>()
            val all = seeds.mapIndexed { i, seed ->
                if (i % 128 == 0) checkCanceled()
                val base = bases[i]
                val id = if (frequencies[base] == 1) base else {
                    val key = PlaylistIdentity.digest("duplicate.v1", base, seed.streamKey, seed.title,
                        seed.group?.trim().orEmpty(), seed.number.orEmpty())
                    val occurrence = occurrences.getOrDefault(key, 0)
                    occurrences[key] = occurrence + 1
                    PlaylistIdentity.digest(key, occurrence.toString())
                }
                val name = seed.group?.trim().orEmpty()
                val group = names.getOrPut(name) { PlaylistIdentity.digest("group.v1", sourceId, name) }
                PlaylistListing(PlaylistRef(sourceId, generation, seed.ordinal, id), seed.title, seed.number, group)
                    .also { buckets.getOrPut(group) { arrayListOf() }.add(it) }
            }
            val labels = names.entries.associate { it.value to it.key }
            return PlaylistIndex(sourceId, generation,
                buckets.map { (id, rows) -> PlaylistGroup(id, labels.getValue(id), rows.size) }, all, buckets)
        }
    }
}

/** Group preferences use stable source-scoped group IDs, not row positions.
 * Explicit overrides survive refresh; previously unknown groups follow showNew. */
/** Only explicit short pipe-delimited provider prefixes are grouped; no language guessing. */
object GroupPrefix {
    // Preserve existing explicit codes and recognize a curated set of full provider prefixes.
    private val patterns = listOf(
        Regex("^\uFEFF?\\s*\\|?\\s*([A-Za-z]{2,3})\\s*\\|"),
        Regex("^\uFEFF?\\s*\\[\\s*([A-Za-z]{2,3})\\s*\\]"),
        // Providers also delimit country codes with bullets/middle dots, often without spaces.
        Regex("^\uFEFF?[\\s\\p{Zs}]*([A-Za-z]{2,3})[\\s\\p{Zs}]*[:：｜•·∙‧●⋅・]"),
        Regex("^\uFEFF?\\s*([A-Za-z]{2,3})\\s+[-–—/]\\s+")
    )
    // Country/language aliases are deliberately explicit. Do not group arbitrary
    // first words (e.g. NETFLIX, DRAMA, ACTION), or inspect words inside a title.
    // Codes remain compatible with stored block preferences.
    private val aliases = mapOf(
        "TURKISH" to "TR", "TURKEY" to "TR", "TÜRKİYE" to "TR", "TÜRKÇE" to "TR",
        "GREECE" to "GR", "GREEK" to "GR", "MALTA" to "MT", "MALTESE" to "MT",
        "GERMANY" to "DE", "GERMAN" to "DE", "DEUTSCH" to "DE", "DEUTSCHLAND" to "DE",
        "RUSSIA" to "RU", "RUSSIAN" to "RU", "РОССИЯ" to "RU", "РУССКИЕ" to "RU",
        "FRANCE" to "FR", "FRENCH" to "FR", "FRANÇAIS" to "FR",
        "SPAIN" to "ES", "SPANISH" to "ES", "ESPAÑOL" to "ES",
        "ITALY" to "IT", "ITALIAN" to "IT", "ITALIANO" to "IT",
        "PORTUGAL" to "PT", "PORTUGUESE" to "PT",
        "POLAND" to "PL", "POLISH" to "PL", "POLSKA" to "PL",
        "NETHERLANDS" to "NL", "DUTCH" to "NL", "BELGIUM" to "BE",
        "UKRAINE" to "UA", "UKRAINIAN" to "UA", "УКРАЇНА" to "UA",
        "ROMANIA" to "RO", "ROMANIAN" to "RO",
        "BULGARIA" to "BG", "BULGARIAN" to "BG",
        "CROATIA" to "HR", "CROATIAN" to "HR", "SERBIA" to "RS", "SERBIAN" to "RS",
        "ALBANIA" to "AL", "ALBANIAN" to "AL",
        "HUNGARY" to "HU", "HUNGARIAN" to "HU",
        "CZECH" to "CZ", "CZECHIA" to "CZ", "SLOVAKIA" to "SK", "SLOVAK" to "SK",
        "SWEDEN" to "SE", "SWEDISH" to "SE", "NORWAY" to "NO", "NORWEGIAN" to "NO",
        "DENMARK" to "DK", "DANISH" to "DK", "FINLAND" to "FI", "FINNISH" to "FI",
        "UNITED KINGDOM" to "UK", "BRITISH" to "UK",
        "UNITED STATES" to "US", "AMERICAN" to "US",
        "ENGLISH" to "EN", "CANADA" to "CA", "AUSTRALIA" to "AU",
        "BRAZIL" to "BR", "BRAZILIAN" to "BR", "MEXICO" to "MX",
        "INDIA" to "IN", "INDIAN" to "IN", "PAKISTAN" to "PK", "PAKISTANI" to "PK",
        "JAPAN" to "JP", "JAPANESE" to "JP", "CHINA" to "CN", "CHINESE" to "CN",
        "KOREAN" to "KR", "SOUTH KOREA" to "KR", "THAILAND" to "TH", "THAI" to "TH"
    )
    private val aliasPattern = Regex("^[\\s\\p{Zs}]*[|\\[]?[\\s\\p{Zs}]*(" +
        aliases.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } +
        ")(?=$|\\s|[\\p{Zs}|\\]:：｜•·∙‧●⋅・/–—-])")

    fun code(name: String): String? {
        val explicit = patterns.firstNotNullOfOrNull { it.find(name)?.groupValues?.get(1) }
        if (explicit != null) return explicit.uppercase(Locale.ROOT)
        val normalized = name.trimStart('\uFEFF').uppercase(Locale.ROOT)
        val alias = aliasPattern.find(normalized)?.groupValues?.get(1) ?: return null
        return aliases[alias]
    }
    fun valid(value: String): Boolean = value.length in 2..3 && value.all { it in 'A'..'Z' }
}

data class PlaylistGroupPolicy(val alphabetical: Boolean = false, val showNew: Boolean = true,
                               val overrides: Map<String, Boolean> = emptyMap(),
                               val disabledPrefixes: Set<String> = emptySet(),
                               val hiddenChannels: Set<String> = emptySet()) {
    fun channelVisible(id: String) = id !in hiddenChannels
    fun setChannelVisible(id: String, visible: Boolean): PlaylistGroupPolicy {
        require(id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' })
        return copy(hiddenChannels = if (visible) hiddenChannels - id else hiddenChannels + id)
    }
    fun visible(id: String) = overrides[id] ?: showNew
    fun visible(id: String, name: String) = visible(id) &&
        (disabledPrefixes.isEmpty() || GroupPrefix.code(name)?.let { it !in disabledPrefixes } != false)
    fun prefixEnabled(prefix: String) = prefix !in disabledPrefixes
    fun setPrefix(prefix: String, enabled: Boolean): PlaylistGroupPolicy {
        require(GroupPrefix.valid(prefix))
        return copy(disabledPrefixes = if (enabled) disabledPrefixes - prefix else disabledPrefixes + prefix)
    }
    fun setVisible(id: String, visible: Boolean) = copy(overrides = overrides + (id to visible))
    fun setAll(ids: List<String>, visible: Boolean) = copy(overrides = overrides + ids.associateWith { visible },
        disabledPrefixes = if (visible) emptySet() else disabledPrefixes)
    fun setShowNew(ids: List<String>, enabled: Boolean) =
        copy(showNew = enabled, overrides = overrides + ids.associateWith { visible(it) })
    val restrictsGroups get() = !showNew || disabledPrefixes.isNotEmpty() || overrides.values.any { !it }
}

object PlaylistStreamPolicy {
    fun validUrl(value: String): Boolean {
        if (value.length > 256 * 1024 || value.any { it.isISOControl() }) return false
        val parsed = value.toHttpUrlOrNull() ?: return false
        return parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.fragment == null
    }
}
