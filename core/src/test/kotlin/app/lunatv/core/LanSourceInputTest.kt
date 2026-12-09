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

    @Test fun contentSelectionReusesProviderRules() {
        val source = Source.create("M3U", SourceKind.M3U)
        val selected = LanSourceInput.selection(source, mapOf("live" to "1", "movies" to "1", "series" to "1"))
        assertTrue(selected.loadLive)
        assertFalse(selected.loadMovies)
        assertFalse(selected.loadSeries)
        assertThrows(IllegalArgumentException::class.java) { LanSourceInput.selection(source, emptyMap()) }
    }
}
