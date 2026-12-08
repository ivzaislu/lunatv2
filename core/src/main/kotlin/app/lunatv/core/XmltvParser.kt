package app.lunatv.core

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2

/** Raw XMLTV channel IDs are case-sensitive. Times are UTC epoch milliseconds. */
class XmltvProgramme(
    val channelId: String, val startMs: Long, val endMs: Long,
    val title: String, val description: String?, val catchupId: String? = null
) {
    override fun toString() = "XmltvProgramme(redacted)"
}

object XmltvTime {
    /** Direct Gregorian conversion without per-date formatter/regex allocation, independent of default device timezone.
     * XMLTV timestamps are modern dates, so no Julian calendar cutover is needed.
     */
    fun parse(value: String?): Long? {
        val raw = value ?: return null
        var left = 0
        var right = raw.length
        while (left < right && raw[left].isWhitespace()) left++
        while (right > left && raw[right - 1].isWhitespace()) right--
        var end = left
        while (end < right && raw[end] in '0'..'9') end++
        val digits = end - left
        if (digits != 12 && digits != 14) return null
        fun number(at: Int, count: Int): Int {
            var result = 0
            for (i in at until at + count) {
                val n = raw[i] - '0'
                if (n !in 0..9) return -1
                result = result * 10 + n
            }
            return result
        }
        val year = number(left, 4)
        val month = number(left + 4, 2)
        val day = number(left + 6, 2)
        val hour = number(left + 8, 2)
        val minute = number(left + 10, 2)
        val second = if (digits == 14) number(left + 12, 2) else 0
        if (year < 1969 || month !in 1..12 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        val daysInMonth = when (month) { 2 -> if (leap) 29 else 28; 4, 6, 9, 11 -> 30; else -> 31 }
        if (day !in 1..daysInMonth) return null
        var offset = 0
        if (end < right) {
            if (!raw[end].isWhitespace()) return null
            while (end < right && raw[end].isWhitespace()) end++
            if (right - end == 1 && raw[end] == 'Z' ||
                right - end == 3 && raw.regionMatches(end, "UTC", 0, 3)) {
                offset = 0
            } else {
                if (right - end != 5 || raw[end] != '+' && raw[end] != '-') return null
                val h = number(end + 1, 2)
                val m = number(end + 3, 2)
                if (h !in 0..23 || m !in 0..59) return null
                offset = (h * 60 + m) * if (raw[end] == '-') -1 else 1
            }
        }
        val before = year.toLong() - 1
        val days = (year - 1970L) * 365 + before / 4 - before / 100 + before / 400 - 477
        val monthStart = when (month) {
            1 -> 0; 2 -> 31; 3 -> 59; 4 -> 90; 5 -> 120; 6 -> 151
            7 -> 181; 8 -> 212; 9 -> 243; 10 -> 273; 11 -> 304; else -> 334
        }
        val epochDay = days + monthStart + day - 1 + if (leap && month > 2) 1 else 0
        val epoch = (epochDay * 86400 + hour * 3600 + minute * 60 + second - offset * 60) * 1000
        return epoch.takeIf { it >= 0 }
    }
}

data class XmltvLimits(
    val maxBytes: Long = 128L * 1024 * 1024,
    val maxProgrammes: Int = 2_000_000,
    val maxMatched: Int = 500_000,
    val maxDepth: Int = 32,
    val maxTextChars: Int = 8192,
    val maxPending: Int = 4096
) {
    init { require(maxBytes > 0 && maxProgrammes > 0 && maxMatched > 0 && maxDepth in 3..128 && maxTextChars > 0 && maxPending in 1..8192) }
}

data class XmltvResult(val scanned: Int, val emitted: Int, val skipped: Int)

/** Caller owns input and stages callbacks until successful EOF. A simple external tv DTD
 * declaration is removed from the bounded ASCII-compatible prolog; all other DTDs/entities
 * are rejected by SAX. Missing stop may use the next strictly later start for that channel.
 */
object XmltvParser {
    // Byte-for-byte view of the bounded prolog. Skip only comments and a normal XML
    // declaration before a simple external SYSTEM doctype. No external subset is loaded.
    // Avoid recursive regex matching on arbitrary provider comments.
    private val externalDtd = Regex(
        """<!DOCTYPE\s+tv\s+SYSTEM\s+(?:"[^"<>\[\]]{1,2048}"|'[^'<>\[\]]{1,2048}')\s*>"""
    )
    private fun withoutExternalDtd(input: InputStream): InputStream {
        val replay = PushbackInputStream(input, 8192)
        val prefix = ByteArray(8192)
        var count = 0
        while (count < prefix.size) {
            val read = input.read(prefix, count, prefix.size - count)
            if (read <= 0) break
            count += read
        }
        val view = String(prefix, 0, count, Charsets.ISO_8859_1)
        var pos = if (view.startsWith("\u00EF\u00BB\u00BF")) 3 else 0
        fun spaces() { while (pos < view.length && view[pos] in " \t\r\n") pos++ }
        spaces()
        if (view.startsWith("<?xml", pos)) {
            val end = view.indexOf("?>", pos + 5)
            if (end >= 0) pos = end + 2
        }
        spaces()
        while (view.startsWith("<!--", pos)) {
            val end = view.indexOf("-->", pos + 4)
            if (end < 0) break
            pos = end + 3
            spaces()
        }
        val declaration = externalDtd.find(view, pos)?.takeIf { it.range.first == pos }?.range
        if (declaration == null) replay.unread(prefix, 0, count)
        else {
            val after = declaration.last + 1
            replay.unread(prefix, after, count - after)
            replay.unread(prefix, 0, declaration.first)
        }
        return replay
    }

    private class Pending(val start: Long, val title: String, val description: String?, val catchupId: String?)

    fun parse(
        input: InputStream,
        wantedIds: Set<String>?,
        fromMs: Long,
        toMs: Long,
        shiftMinutes: Int = 0,
        limits: XmltvLimits = XmltvLimits(),
        checkCanceled: () -> Unit = {},
        onChannel: (XmltvChannel) -> Unit = {},
        onReadProgress: () -> Unit = {},
        onProgramme: (XmltvProgramme) -> Unit
    ): XmltvResult {
        require(fromMs >= 0 && toMs > fromMs && shiftMinutes in -1440..1440)
        val shift = shiftMinutes * 60_000L
        val timestamps = XmltvTimestampCache()
        val channelIds = XmltvChannelIds()
        val earliestPending = (fromMs - 12 * 3600000L).coerceAtLeast(0)
        fun validId(raw: String?): String? =
            raw?.takeIf { it.length <= 8192 && it.isNotBlank() && (wantedIds == null || it in wantedIds) }
                ?.let(channelIds::canonical)
        val bounded = object : FilterInputStream(input) {
            private var count = 0L
            private fun account(n: Int) {
                if (n > 0) {
                    count += n
                    if (count > limits.maxBytes) throw IOException("XMLTV size limit")
                    onReadProgress()
                }
            }
            override fun read(): Int { checkCanceled(); return super.read().also { if (it >= 0) account(1) } }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                checkCanceled()
                return super.read(b, off, len).also { account(it) }
            }
            override fun close() {} // caller owns stream
        }
        var depth = 0
        var rootSeen = false
        var scanned = 0
        var emitted = 0
        var skipped = 0
        var channel: String? = null
        var declaredId: String? = null
        var declaredIcon: String? = null
        val displayNames = ArrayList<String>(8)
        var declaredCount = 0
        var start: Long? = null
        var end: Long? = null
        var missingStop = false
        var captureProgramme = false
        var title: String? = null
        var description: String? = null
        var catchupId: String? = null
        var capture: String? = null
        val buffer = StringBuilder()
        val pending = linkedMapOf<String, Pending>()
        fun emit(id: String, a: Long, b: Long, name: String, desc: String?, archiveId: String?) {
            if (a >= 0 && b > a && b > fromMs && a < toMs) {
                if (++emitted > limits.maxMatched) throw SAXException("XMLTV matched limit")
                onProgramme(XmltvProgramme(id, a, b, name, desc, archiveId))
                onReadProgress()
            } else skipped++
        }
        val handler = object : DefaultHandler2() {
            override fun startDTD(name: String?, publicId: String?, systemId: String?) {
                throw SAXException("XMLTV DTD unsupported")
            }
            override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
                throw SAXException("XMLTV external entity unsupported")
            }
            override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource {
                throw SAXException("XMLTV external entity unsupported")
            }
            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                checkCanceled()
                depth++
                if (depth > limits.maxDepth) throw SAXException("XMLTV depth limit")
                if (depth == 1) {
                    if (qName != "tv") throw SAXException("Invalid XMLTV root")
                    rootSeen = true
                }
                if (depth == 2 && qName == "channel") {
                    if (++declaredCount > 100_000) throw SAXException("XMLTV channel limit")
                    declaredId = validId(attrs.getValue("id"))
                    displayNames.clear()
                    declaredIcon = null
                }
                if (depth == 3 && qName == "icon" && declaredId != null && declaredIcon == null) {
                    declaredIcon = attrs.getValue("src")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 8192 && it.none(Char::isISOControl) }
                }
                if (depth == 3 && qName == "display-name" && declaredId != null && displayNames.size < 8) {
                    capture = qName
                    buffer.setLength(0)
                }
                if (depth == 2 && qName == "programme") {
                    if (++scanned > limits.maxProgrammes) throw SAXException("XMLTV programme limit")
                    channel = validId(attrs.getValue("channel"))
                    start = channel?.let { timestamps.read(attrs.getValue("start"))?.plus(shift) }
                    val rawStop = attrs.getValue("stop")
                    missingStop = rawStop.isNullOrBlank()
                    end = channel?.let { timestamps.read(rawStop)?.plus(shift) }
                    val id = channel
                    if (id != null) {
                        pending.remove(id)?.let { previous ->
                            val next = start
                            // Never invent a duration at EOF or bridge a very large gap.
                            if (next != null && next > previous.start && next - previous.start <= 12 * 3600000L)
                                emit(id, previous.start, next, previous.title, previous.description, previous.catchupId)
                            else skipped++
                        }
                    }
                    val a = start; val b = end
                    captureProgramme = a != null && a >= 0 && a < toMs &&
                        (b != null && b > a && b > fromMs || missingStop && a >= earliestPending)
                    title = null; description = null
                    catchupId = if (captureProgramme) attrs.getValue("catchup-id")?.takeIf {
                        it.isNotBlank() && it.length <= 8192 && it.none { c -> c.isISOControl() || c.isWhitespace() }
                    } else null
                }
                if (depth == 3 && captureProgramme && channel != null &&
                    ((qName == "title" && title == null) || (qName == "desc" && description == null))) {
                    capture = qName
                    buffer.setLength(0)
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                checkCanceled()
                if (capture != null) {
                    val remaining = limits.maxTextChars - buffer.length
                    if (remaining > 0) buffer.append(ch, start, minOf(length, remaining))
                }
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                checkCanceled()
                if (depth == 3 && capture == qName) {
                    // Trim the existing buffer before allocating the final String.
                    // Kotlin trim() uses the same Char.isWhitespace predicate.
                    var left = 0
                    var right = buffer.length
                    while (left < right && buffer[left].isWhitespace()) left++
                    while (right > left && buffer[right - 1].isWhitespace()) right--
                    val value = if (left < right) buffer.substring(left, right) else null
                    when (qName) {
                        "title" -> title = value
                        "desc" -> description = value
                        "display-name" -> value?.take(512)?.let { if (it !in displayNames) displayNames.add(it) }
                    }
                    capture = null; buffer.setLength(0)
                }
                if (depth == 2 && qName == "channel") {
                    declaredId?.let { onChannel(XmltvChannel(it, displayNames.toList(), declaredIcon)) }
                    declaredId = null
                    declaredIcon = null
                    displayNames.clear()
                }
                if (depth == 2 && qName == "programme") {
                    val id = channel; val a = start; val b = end; val name = title
                    if (id != null && a != null && a >= 0 && name != null) {
                        if (b != null) emit(id, a, b, name, description, catchupId)
                        else if (missingStop && a < toMs && a >= earliestPending) {
                            if (pending.size >= limits.maxPending) throw SAXException("XMLTV pending limit")
                            pending[id] = Pending(a, name, description, catchupId)
                        } else skipped++
                    } else skipped++
                    channel = null; capture = null; catchupId = null
                }
                depth--
            }
        }
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
        val reader = factory.newSAXParser().xmlReader
        reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
        reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.contentHandler = handler
        reader.entityResolver = handler
        reader.errorHandler = handler
        reader.parse(InputSource(withoutExternalDtd(bounded)))
        checkCanceled()
        if (!rootSeen || depth != 0) throw SAXException("Incomplete XMLTV")
        return XmltvResult(scanned, emitted, skipped + pending.size)
    }
}
