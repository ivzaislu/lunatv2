package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class SourceTest {
    @Test fun vportalIsVodOnlyAndIdentityIsIndependent() {
        val a = Source.create("Portal", SourceKind.VPORTAL)
        val b = Source.create("Portal", SourceKind.VPORTAL)
        assertFalse(a.loadLive)
        assertTrue(a.loadMovies && a.loadSeries)
        assertNotEquals(a.id, b.id)
    }
    @Test fun m3uSelectionDoesNotEnableUnsupportedVod() {
        val source = SourceInput.selection(Source.create("List", SourceKind.M3U), true, true, true)
        assertTrue(source.loadLive)
        assertFalse(source.loadMovies)
        assertFalse(source.loadSeries)
    }
    @Test fun connectionIsValidatedWithoutPrintingSecrets() {
        val c = SourceInput.validate(SourceKind.VPORTAL, Connection("https://example.test/api", portalKey = "private-key"))
        assertEquals("https://example.test/api/", c.endpoint)
        assertFalse(c.toString().contains("private-key"))
        assertFalse(c.toString().contains("example.test"))
    }
    @Test fun invalidCredentialsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SourceInput.validate(SourceKind.XTREAM, Connection("https://example.test"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SourceInput.validate(SourceKind.STALKER, Connection("https://example.test", mac = "invalid"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SourceInput.validate(SourceKind.M3U, Connection("file:///private"))
        }
    }
    @Test fun macIsNormalized() {
        val c = SourceInput.validate(SourceKind.STALKER, Connection("http://example.test/c/", mac = "00:1a:79:00:ab:cd"))
        assertEquals("00:1A:79:00:AB:CD", c.mac)
    }
    @Test fun opaquePlaybackValuesAreRedacted() {
        assertEquals("PlaybackLocator(redacted)", PlaybackLocator("secret").toString())
        assertEquals("PlayableStream(redacted)", PlayableStream("https://example.test/secret").toString())
        assertEquals("PageCursor(redacted)", PageCursor("secret").toString())
    }
}
