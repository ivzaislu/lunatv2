package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class LanSourceInputTest {
    @Test fun xtreamFullLinkUsesExistingParser() {
        val c = LanSourceInput.parse(SourceKind.XTREAM, mapOf("ack" to "1",
            "fullLink" to "https://provider.test/get.php?username=alice&password=p%26w",
            "format" to "TS", "shift" to "30"))
        assertEquals("https://provider.test/", c.endpoint)
        assertEquals("alice", c.username)
        assertEquals("p&w", c.password)
        assertEquals("TS", c.liveFormat)
        assertEquals(30, c.epgShiftMinutes)
        assertEquals("provider.test", LanSourceInput.name("", c))
        assertFalse(c.toString().contains("p&w"))
    }

    @Test fun omittedFieldsAndExplicitOptionalClearAreDifferent() {
        val previous = SourceInput.validate(SourceKind.STALKER, Connection(
            "https://portal.test/", username = "old", password = "old-secret",
            mac = "00:1A:79:01:02:03", userAgent = "old-agent",
            epgUrl = "https://guide.test/private.xml?token=secret", serial = "serial",
            deviceId = "device", deviceId2 = "device2", signature = "signature",
            epgShiftMinutes = -60))
        val next = LanSourceInput.parse(SourceKind.STALKER, mapOf(
            "ack" to "1", "endpoint" to "", "username" to "",
            "password" to "new-secret", "clear_userAgent" to "1",
            "clear_signature" to "1"), previous)
        assertEquals(previous.endpoint, next.endpoint)
        assertEquals(previous.username, next.username)
        assertEquals("new-secret", next.password)
        assertEquals(previous.mac, next.mac)
        assertEquals(previous.epgUrl, next.epgUrl)
        assertEquals(previous.serial, next.serial)
        assertEquals(previous.deviceId2, next.deviceId2)
        assertEquals(-60, next.epgShiftMinutes)
        assertEquals("", next.userAgent)
        assertEquals("", next.signature)
    }

    @Test fun rejectsUnsupportedAmbiguousOrUnacknowledgedInputs() {
        fun bad(kind: SourceKind, form: Map<String, String>, previous: Connection? = null) {
            assertThrows(IllegalArgumentException::class.java) { LanSourceInput.parse(kind, form, previous) }
        }
        bad(SourceKind.M3U, mapOf("endpoint" to "https://provider.test/list.m3u"))
        bad(SourceKind.M3U, mapOf("ack" to "1", "endpoint" to "file:///data/local/list"))
        bad(SourceKind.M3U, mapOf("ack" to "1", "endpoint" to "https://provider.test/list", "unknown" to "1"))
        bad(SourceKind.STALKER, mapOf("ack" to "1", "endpoint" to "https://portal.test/", "mac" to "invalid"))
        bad(SourceKind.XTREAM, mapOf("ack" to "1", "fullLink" to "https://provider.test/get.php?username=a&password=b",
            "endpoint" to "https://other.test/"))
        bad(SourceKind.XTREAM, mapOf("ack" to "1", "clear_password" to "1"),
            Connection("https://provider.test/", "a", "b"))
        bad(SourceKind.STALKER, mapOf("ack" to "1", "password" to "new", "clear_password" to "1"),
            Connection("https://portal.test/", mac = "00:1A:79:01:02:03"))
        bad(SourceKind.VPORTAL, mapOf("ack" to "1"))
    }

    @Test fun vportalCabinetAndManualFieldsUseExistingParser() {
        val c = LanSourceInput.parse(SourceKind.VPORTAL, mapOf("ack" to "1",
            "fullLink" to "portal::[key:private-key]https://provider.test/cabinet", "movies" to "1"))
        assertEquals("https://provider.test/cabinet/", c.endpoint)
        assertEquals("private-key", c.portalKey)
        assertFalse(c.toString().contains("private-key"))
        val edited = LanSourceInput.parse(SourceKind.VPORTAL, mapOf("ack" to "1",
            "endpoint" to "", "portalKey" to "", "series" to "1"), c)
        assertEquals(c.endpoint, edited.endpoint)
        assertEquals(c.portalKey, edited.portalKey)
        val next = LanSourceInput.parse(SourceKind.VPORTAL, mapOf("ack" to "1",
            "portalKey" to "replacement", "series" to "1"), c)
        assertEquals("replacement", next.portalKey)
        val selection = LanSourceInput.selection(Source.create("Portal", SourceKind.VPORTAL), mapOf("series" to "1"))
        assertFalse(selection.loadLive)
        assertFalse(selection.loadMovies)
        assertTrue(selection.loadSeries)
    }

    @Test fun vportalRejectsAmbiguousAndLiveOnlyFields() {
        val previous = Connection("https://provider.test/", portalKey = "secret")
        val base = mapOf("ack" to "1")
        for (extra in listOf(mapOf("fullLink" to "portal::[key:new]https://provider.test/", "portalKey" to "other"),
                mapOf("clear_portalKey" to "1"), mapOf("live" to "1"), mapOf("shift" to "0"),
                mapOf("format" to "AUTO"), mapOf("epgUrl" to "https://provider.test/guide"),
                mapOf("endpoint" to "https://provider.test/?key=secret"))) {
            assertThrows(IllegalArgumentException::class.java) {
                LanSourceInput.parse(SourceKind.VPORTAL, base + extra, previous)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            LanSourceInput.selection(Source.create("Portal", SourceKind.VPORTAL), mapOf("live" to "1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LanSourceInput.selection(Source.create("Portal", SourceKind.VPORTAL), emptyMap())
        }
    }

    @Test fun contentSelectionReusesProviderRules() {
        val source = Source.create("M3U", SourceKind.M3U)
        val selected = LanSourceInput.selection(source, mapOf("live" to "1", "movies" to "1", "series" to "1"))
        assertTrue(selected.loadLive)
        assertFalse(selected.loadMovies)
        assertFalse(selected.loadSeries)
        assertThrows(IllegalArgumentException::class.java) { LanSourceInput.selection(source, emptyMap()) }
    }
}
