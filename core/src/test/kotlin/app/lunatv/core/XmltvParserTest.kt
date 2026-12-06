package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CancellationException

class XmltvParserTest {
    private val from = XmltvTime.parse("20261206120000 +0000")!!
    private val to = from + 7200000L

    private fun parse(xml: String, limits: XmltvLimits = XmltvLimits(), shift: Int = 0): List<XmltvProgramme> {
        val programmes = mutableListOf<XmltvProgramme>()
        XmltvParser.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), setOf("one"), from, to,
            shift, limits, onProgramme = { programmes.add(it) })
        return programmes
    }

    @Test fun timestampsUseUtcAndStrictCalendar() {
        assertEquals(from, XmltvTime.parse("20261206130000 +0100"))
        assertEquals(from, XmltvTime.parse("20261206070000 -0500"))
        assertEquals(from, XmltvTime.parse("20261206120000"))
        assertEquals(from, XmltvTime.parse("202612061200 UTC"))
        assertNull(XmltvTime.parse("20260230120000 +0000"))
        assertNull(XmltvTime.parse("20261206120000 +0060"))
        assertNull(XmltvTime.parse("20261206120000 nonsense"))
    }

    @Test fun exactIdsWindowAndShift() {
        val xml = """<tv>
            <programme channel="one" start="20261206103000 +0000" stop="20261206113000 +0000">
                <title>News &amp; weather</title><desc>Details</desc>
            </programme>
            <programme channel="One" start="20261206120000" stop="20261206130000"><title>Wrong ID</title></programme>
            <programme channel="one" start="20261206130000"><title>No stop</title></programme>
            <programme channel="one" start="20261206130000" stop="20261206140000"><title>Outside after shift</title></programme>
        </tv>"""
        val result = parse(xml, shift = 60)
        assertEquals(1, result.size)
        assertEquals("News & weather", result.single().title)
        assertEquals("Details", result.single().description)
        assertEquals(from - 1800000L, result.single().startMs)
        assertEquals(from + 1800000L, result.single().endMs)
    }

    @Test fun malformedAndDtdAreRejected() {
        assertThrows(SAXException::class.java) { parse("<html/>") }
        assertThrows(SAXException::class.java) { parse("<tv>") }
        assertThrows(SAXException::class.java) {
            parse("""<!DOCTYPE tv [<!ENTITY x SYSTEM "file:///etc/passwd">]><tv>&x;</tv>""")
        }
    }

    @Test fun boundedInputAndDepth() {
        assertThrows(IOException::class.java) {
            parse("<tv>" + " ".repeat(512) + "</tv>", XmltvLimits(maxBytes = 32))
        }
        assertThrows(SAXException::class.java) {
            parse("<tv><a><b><c/></b></a></tv>", XmltvLimits(maxDepth = 3))
        }
    }

    @Test fun cancellationPropagates() {
        assertThrows(CancellationException::class.java) {
            XmltvParser.parse("<tv/>".byteInputStream(), setOf("one"), from, to,
                checkCanceled = { throw CancellationException() }, onProgramme = {})
        }
    }
}
