package app.lunatv.core

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2

/** Raw XMLTV channel IDs are case-sensitive. Times are UTC epoch milliseconds. */
class XmltvProgramme(
    val channelId: String, val startMs: Long, val endMs: Long,
    val title: String, val description: String?
) {
    override fun toString() = "XmltvProgramme(redacted)"
}

object XmltvTime {
    private val syntax = Regex("""(\d{12}|\d{14})(?:\s+([+-]\d{4}|Z|UTC))?""")
    fun parse(value: String?): Long? {
        val match = syntax.matchEntire(value?.trim() ?: return null) ?: return null
        val digits = match.groupValues[1]
        val offset = match.groupValues[2].let { if (it.isEmpty() || it == "Z" || it == "UTC") "+0000" else it }
        if (offset.substring(1, 3).toInt() > 23 || offset.substring(3).toInt() > 59) return null
        val format = SimpleDateFormat(if (digits.length == 14) "yyyyMMddHHmmss Z" else "yyyyMMddHHmm Z", Locale.US)
        format.isLenient = false
        format.timeZone = TimeZone.getTimeZone("UTC")
        return try { format.parse("$digits $offset")?.time?.takeIf { it >= 0 } }
        catch (_: java.text.ParseException) { null }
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

    private class Pending(val start: Long, val title: String, val description: String?)

    fun parse(
        input: InputStream,
        wantedIds: Set<String>?,
        fromMs: Long,
        toMs: Long,
        shiftMinutes: Int = 0,
        limits: XmltvLimits = XmltvLimits(),
        checkCanceled: () -> Unit = {},
        onChannel: (XmltvChannel) -> Unit = {},
        onProgramme: (XmltvProgramme) -> Unit
    ): XmltvResult {
        require(fromMs >= 0 && toMs > fromMs && shiftMinutes in -1440..1440)
        val shift = shiftMinutes * 60_000L
        val bounded = object : FilterInputStream(input) {
            private var count = 0L
            private fun account(n: Int) {
                if (n > 0) { count += n; if (count > limits.maxBytes) throw IOException("XMLTV size limit") }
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
        val displayNames = ArrayList<String>(8)
        var declaredCount = 0
        var start: Long? = null
        var end: Long? = null
        var missingStop = false
        var title: String? = null
        var description: String? = null
        var capture: String? = null
        val buffer = StringBuilder()
        val pending = linkedMapOf<String, Pending>()
        fun emit(id: String, a: Long, b: Long, name: String, desc: String?) {
            if (a >= 0 && b > a && b > fromMs && a < toMs) {
                if (++emitted > limits.maxMatched) throw SAXException("XMLTV matched limit")
                onProgramme(XmltvProgramme(id, a, b, name, desc))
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
                    declaredId = attrs.getValue("id")?.takeIf { it.isNotBlank() && it.length <= 8192 &&
                        (wantedIds == null || it in wantedIds) }
                    displayNames.clear()
                }
                if (depth == 3 && qName == "display-name" && declaredId != null && displayNames.size < 8) {
                    capture = qName
                    buffer.setLength(0)
                }
                if (depth == 2 && qName == "programme") {
                    if (++scanned > limits.maxProgrammes) throw SAXException("XMLTV programme limit")
                    channel = attrs.getValue("channel")?.takeIf { it.isNotBlank() && it.length <= 8192 && (wantedIds == null || it in wantedIds) }
                    start = channel?.let { XmltvTime.parse(attrs.getValue("start"))?.plus(shift) }
                    val rawStop = attrs.getValue("stop")
                    missingStop = rawStop.isNullOrBlank()
                    end = channel?.let { XmltvTime.parse(rawStop)?.plus(shift) }
                    val id = channel
                    if (id != null) {
                        pending.remove(id)?.let { previous ->
                            val next = start
                            // Never invent a duration at EOF or bridge a very large gap.
                            if (next != null && next > previous.start && next - previous.start <= 12 * 3600000L)
                                emit(id, previous.start, next, previous.title, previous.description)
                            else skipped++
                        }
                    }
                    title = null; description = null
                }
                if (depth == 3 && channel != null &&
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
                    val value = buffer.toString().trim().takeIf { it.isNotEmpty() }
                    when (qName) {
                        "title" -> title = value
                        "desc" -> description = value
                        "display-name" -> value?.take(512)?.let { if (it !in displayNames) displayNames.add(it) }
                    }
                    capture = null; buffer.setLength(0)
                }
                if (depth == 2 && qName == "channel") {
                    declaredId?.let { onChannel(XmltvChannel(it, displayNames.toList())) }
                    declaredId = null
                    displayNames.clear()
                }
                if (depth == 2 && qName == "programme") {
                    val id = channel; val a = start; val b = end; val name = title
                    if (id != null && a != null && a >= 0 && name != null) {
                        if (b != null) emit(id, a, b, name, description)
                        else if (missingStop && a < toMs && a >= (fromMs - 12 * 3600000L).coerceAtLeast(0)) {
                            if (pending.size >= limits.maxPending) throw SAXException("XMLTV pending limit")
                            pending[id] = Pending(a, name, description)
                        } else skipped++
                    } else skipped++
                    channel = null; capture = null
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
