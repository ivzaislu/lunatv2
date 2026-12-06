package app.lunatv.core

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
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
    val maxTextChars: Int = 8192
) {
    init { require(maxBytes > 0 && maxProgrammes > 0 && maxMatched > 0 && maxDepth in 3..128 && maxTextChars > 0) }
}

data class XmltvResult(val scanned: Int, val emitted: Int, val skipped: Int)

/** Caller owns input and stages callbacks until successful EOF. DTDs/entities are rejected.
 * Input must already be decompressed; byte limit applies to decoded XML, not compressed wire bytes.
 * Missing/invalid stop times are skipped rather than inventing programme durations.
 */
object XmltvParser {
    fun parse(
        input: InputStream,
        wantedIds: Set<String>,
        fromMs: Long,
        toMs: Long,
        shiftMinutes: Int = 0,
        limits: XmltvLimits = XmltvLimits(),
        checkCanceled: () -> Unit = {},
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
        var start: Long? = null
        var end: Long? = null
        var title: String? = null
        var description: String? = null
        var capture: String? = null
        val buffer = StringBuilder()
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
                if (depth == 2 && qName == "programme") {
                    if (++scanned > limits.maxProgrammes) throw SAXException("XMLTV programme limit")
                    channel = attrs.getValue("channel")?.takeIf { it.length <= 8192 && it in wantedIds }
                    start = channel?.let { XmltvTime.parse(attrs.getValue("start"))?.plus(shift) }
                    end = channel?.let { XmltvTime.parse(attrs.getValue("stop"))?.plus(shift) }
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
                    if (qName == "title") title = value else description = value
                    capture = null; buffer.setLength(0)
                }
                if (depth == 2 && qName == "programme") {
                    val id = channel; val a = start; val b = end; val name = title
                    if (id != null && a != null && b != null && a >= 0 && b > a &&
                        b > fromMs && a < toMs && name != null) {
                        if (++emitted > limits.maxMatched) throw SAXException("XMLTV matched limit")
                        onProgramme(XmltvProgramme(id, a, b, name, description))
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
        reader.parse(InputSource(bounded))
        checkCanceled()
        if (!rootSeen || depth != 0) throw SAXException("Incomplete XMLTV")
        return XmltvResult(scanned, emitted, skipped)
    }
}
