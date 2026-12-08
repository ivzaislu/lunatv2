package app.lunatv.core

/**
 * Per-document direct-mapped cache. Equal raw timestamps always have equal UTC
 * values; collisions simply replace one slot, not the result of parsing.
 * Bounded even if a provider generates unique timestamps or huge attributes.
 */
internal class XmltvTimestampCache(
    private val slots: Int = 8192,
    private val parse: (String) -> Long? = XmltvTime::parse
) {
    init { require(slots in 1..8192 && (slots and (slots - 1)) == 0) }
    private val keys = arrayOfNulls<String>(slots)
    private val values = LongArray(slots)
    fun read(raw: String?): Long? {
        if (raw == null) return null
        if (raw.length > 64) return parse(raw)
        val hash = raw.hashCode()
        val index = (hash xor (hash ushr 16)) and (slots - 1)
        if (keys[index] != raw) {
            val result = parse(raw)
            keys[index] = raw
            values[index] = result ?: -1L
        }
        val value = values[index]
        return if (value >= 0) value else null
    }
}

/** Reuse IDs in programme batches and channel metadata, without String.intern()
 * or a process-wide pool. Large or colliding IDs still compare by exact value.
 */
internal class XmltvChannelIds(private val slots: Int = 8192) {
    init { require(slots in 1..8192 && (slots and (slots - 1)) == 0) }
    private val keys = arrayOfNulls<String>(slots)
    fun canonical(raw: String): String {
        if (raw.length > 128) return raw
        val hash = raw.hashCode()
        val index = (hash xor (hash ushr 16)) and (slots - 1)
        val old = keys[index]
        if (old != null && old == raw) return old
        keys[index] = raw
        return raw
    }
}
