package app.lunatv.player.data

import app.lunatv.core.LanSettingsPanel
import org.junit.Assert.*
import org.junit.Test

class LanGuideFeedRouteTest {
    @Test fun feedLabelUsesConfiguredNameOrActualHostWithoutSecrets() {
        val url = "https://provider.test/private-token/guide.xml?token=hidden"
        assertEquals("provider.test", guideFeedHost(url))
        assertEquals("provider.test", guideFeedDisplayName(url, emptyMap()))
        assertEquals("My EPG", guideFeedDisplayName(url, mapOf(epgFeedScope(url) to "My EPG")))
        assertEquals("provider.test", guideFeedDisplayName(url, mapOf(epgFeedScope(url) to " ")))
        assertFalse(guideFeedHost(url).contains("private-token"))
        assertFalse(guideFeedHost(url).contains("hidden"))
    }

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
