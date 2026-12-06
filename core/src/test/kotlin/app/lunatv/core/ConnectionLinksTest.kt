package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ConnectionLinksTest {
    @Test fun vportalCabinetLink() {
        val c = ConnectionLinks.vportal("portal::[key:test-key]https://example.test/api")
        assertEquals("https://example.test/api/", c.endpoint)
        assertEquals("test-key", c.portalKey)
        assertFalse(c.toString().contains("test-key"))
    }
    @Test fun xtreamLinkKeepsPrefixAndDecodesPassword() {
        val c = ConnectionLinks.xtream("https://example.test/service/get.php?username=user&password=a%26b&type=m3u_plus")
        assertEquals("https://example.test/service", c.endpoint.trimEnd('/'))
        assertEquals("user", c.username)
        assertEquals("a&b", c.password)
    }
    @Test fun rejectsAmbiguousLinks() {
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionLinks.xtream("https://example.test/get.php?username=x&username=y&password=z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionLinks.vportal("portal::[key:x]https://example.test/a?token=y")
        }
    }
    @Test fun selectionKeepsVodOnlySourceVodOnly() {
        val s = Source.create("Test", SourceKind.VPORTAL)
        assertFalse(SourceInput.selection(s, true, true, false).loadLive)
        assertThrows(IllegalArgumentException::class.java) { SourceInput.selection(s, true, false, false) }
    }
    @Test fun advancedParametersPreserved() {
        val c = SourceInput.validate(SourceKind.STALKER, Connection("http://example.test/c/",
            mac = "00:1A:79:00:AA:BB", serial = "ABC", deviceId = "id1", deviceId2 = "id2",
            signature = "sig", epgUrl = "https://example.test/guide.xml", epgShiftMinutes = -60))
        assertEquals("ABC", c.serial)
        assertEquals("id2", c.deviceId2)
        assertEquals(-60, c.epgShiftMinutes)
    }
}
