package app.lunatv.player.data

import app.lunatv.core.LanSettingsPanel
import org.junit.Assert.*
import org.junit.Test

class LanGuideFeedRouteTest {
    @Test fun feedRouteUsesSafeDigestAndResolvesOriginalUrlWithoutExposingIt() {
        val first = "https://example.test/guide.xml?token=private"
        val second = "https://example.test/other.xml"
        val id = lanGuideFeedId(first)
        assertFalse(LanSettingsPanel.validSection("feed/" + epgFeedScope(first)))
        assertTrue(LanSettingsPanel.validSection("feed/$id"))
        assertTrue(id.matches(Regex("[a-f0-9]{64}")))
        assertFalse(id.contains("private"))
        assertEquals(first, lanGuideFeedUrl(listOf(second, first), id))
        assertEquals(second, lanGuideFeedUrl(listOf(first, second), lanGuideFeedId(second)))
        assertNull(lanGuideFeedUrl(listOf(second), id))
        assertNull(lanGuideFeedUrl(listOf(first), epgFeedScope(first)))
    }
}
