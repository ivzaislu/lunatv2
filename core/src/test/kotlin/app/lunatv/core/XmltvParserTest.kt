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

    @Test fun catchupIdsAreBoundToProgrammeIncludingPendingStop() {
        val xml = """<tv>
            <programme channel="one" start="20261206120000" catchup-id="record-1"><title>First</title></programme>
            <programme channel="one" start="20261206123000" stop="20261206130000" catchup-id="https://archive.test/v?id=2&amp;token=abc"><title>Second</title></programme>
            <programme channel="one" start="20261206130000" stop="20261206133000"><title>Third</title></programme>
            <programme channel="one" start="20261206133000" stop="20261206140000" catchup-id="bad id"><title>Fourth</title></programme>
        </tv>"""
        val result = parse(xml)
        assertEquals(listOf("record-1", "https://archive.test/v?id=2&token=abc", null, null), result.map { it.catchupId })
        assertEquals(from + 1800000L, result.first().endMs)
        assertFalse(result[1].toString().contains("token"))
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

    @Test fun malformedAndUnsafeDtdAreRejected() {
        assertThrows(SAXException::class.java) { parse("<html/>") }
        assertThrows(SAXException::class.java) { parse("<tv>") }
        assertThrows(SAXException::class.java) {
            parse("""<!DOCTYPE tv [<!ENTITY x SYSTEM "file:///etc/passwd">]><tv>&x;</tv>""")
        }
    }

    @Test fun simpleExternalDtdIsIgnoredWithoutFetching() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <!-- Provider guide -->
            <!DOCTYPE tv SYSTEM "file:///nonexistent/xmltv.dtd">
            <tv><programme channel="one" start="20261206120000" stop="20261206130000">
            <title>News &amp; weather</title></programme></tv>"""
        assertEquals("News & weather", parse(xml).single().title)
        assertThrows(SAXException::class.java) {
            parse("""<!DOCTYPE tv SYSTEM "xmltv.dtd" [<!ENTITY x "expanded">]><tv>&x;</tv>""")
        }
        assertThrows(SAXException::class.java) {
            parse("""<!DOCTYPE tv [<!ENTITY x "expanded">]><tv>&x;</tv>""")
        }
        assertThrows(SAXException::class.java) {
            parse("""<!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>&unknown;</tv>""")
        }
    }

    @Test fun missingStopUsesNextStartForSameChannelOnly() {
        val xml = """<tv>
            <programme channel="one" start="20261206113000"><title>First</title></programme>
            <programme channel="other" start="20261206120000" stop="20261206123000"><title>Other</title></programme>
            <programme channel="one" start="20261206123000" stop="20261206130000"><title>Second</title></programme>
            <programme channel="one" start="20261206130000" stop="bad"><title>Invalid stop</title></programme>
            <programme channel="one" start="20261206133000"><title>Unfinished</title></programme>
        </tv>"""
        val result = parse(xml)
        assertEquals(listOf("First", "Second"), result.map { it.title })
        assertEquals(from + 1800000L, result.first().endMs)
    }

    @Test fun missingStopDoesNotInventLongOrReverseIntervals() {
        val xml = """<tv>
            <programme channel="one" start="20261206120000"><title>Reverse</title></programme>
            <programme channel="one" start="20261206110000"><title>Long gap</title></programme>
            <programme channel="one" start="20261207010000"><title>Last</title></programme>
        </tv>"""
        assertTrue(parse(xml).isEmpty())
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
    @Test fun channelAliasesAreBoundedAndNormalizedWithoutRemovingVariants() {
        val channels = mutableListOf<XmltvChannel>()
        XmltvParser.parse("""<tv>
            <channel id="one"><display-name lang="de">Das Erste HD</display-name>
            <display-name>ARD</display-name><display-name>ARD</display-name></channel>
            <channel id="other"><display-name>Other</display-name></channel>
            </tv>""".byteInputStream(), null, from, to,
            onChannel = { channels.add(it) }, onProgramme = {})
        assertEquals(listOf("Das Erste HD", "ARD"), channels.first().names)
        assertEquals(2, channels.size)
        assertEquals("das erste hd", GuideChannelNames.normalize(" DAS-Erste  HD "))
        assertNotEquals(GuideChannelNames.normalize("Das Erste HD"), GuideChannelNames.normalize("Das Erste"))
        assertNotEquals(GuideChannelNames.normalize("News DE"), GuideChannelNames.normalize("News UK"))
        assertNotEquals(GuideChannelNames.normalize("News +1"), GuideChannelNames.normalize("News 1"))
    }
    @Test fun directTimestampConversionMatchesGregorianReference() {
        val format = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss xx", java.util.Locale.ROOT)
        for (year in listOf(1970, 1999, 2000, 2024, 2026, 2100, 2400, 9999)) {
            for (month in 1..12) {
                val last = java.time.YearMonth.of(year, month).lengthOfMonth()
                for (day in listOf(1, last)) {
                    for (minutes in listOf(-330, 0, 60, 345, 720)) {
                        val date = java.time.OffsetDateTime.of(year, month, day, 23, 58, 59, 0,
                            java.time.ZoneOffset.ofTotalSeconds(minutes * 60))
                        val expected = date.toInstant().toEpochMilli()
                        assertEquals(date.format(format), expected, XmltvTime.parse(date.format(format)))
                    }
                }
            }
        }
        assertEquals(0L, XmltvTime.parse("19700101000000 Z"))
        assertEquals(0L, XmltvTime.parse("19691231230000 -0100"))
        assertNull(XmltvTime.parse("19691231235959 Z"))
        assertNull(XmltvTime.parse("21000229120000"))
        assertNull(XmltvTime.parse("20261206240000"))
        assertNull(XmltvTime.parse("20261206125960"))
        assertNull(XmltvTime.parse("20261206120000+0100"))
        assertNull(XmltvTime.parse("20261206120000 +2400"))
    }
    @Test fun repeatedTimesAndChannelIdsPreserveProgrammeSemantics() {
        val xml = buildString {
            append("<tv>")
            repeat(400) { i ->
                append("""<programme channel="one" start="20261206120000" stop="20261206123000"><title>  Name $i  </title><desc>  &amp; text  </desc></programme>""")
            }
            append("</tv>")
        }
        val result = parse(xml)
        assertEquals(400, result.size)
        assertTrue(result.all { it.startMs == from && it.endMs == from + 1800000L && it.description == "& text" })
        assertEquals((0 until 400).map { "Name $it" }, result.map { it.title })
        assertTrue(result.all { it.channelId === result.first().channelId })
    }
}
