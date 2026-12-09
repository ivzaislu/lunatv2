package app.lunatv.player.data

import android.app.Application
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class GuideFeedSettingsTest {
    @Test fun labelEditsKeepUrlAndAssignmentsAndAddressEditsRemapAssignments() = runBlocking {
        val settings = SettingsRepository(RuntimeEnvironment.getApplication())
        val a = "https://epg.example.org/a.xml?token=private"
        val b = "https://epg.example.net/b.xml"
        val c = "https://epg.example.org/new.xml"
        val id = "epg-settings-test"
        try {
            settings.setGuideFeeds(listOf(a, b))
            settings.setPlaylistGuide(id, setOf(epgFeedScope(a)))
            assertEquals("epg.example.org", guideFeedDisplayName(a, emptyMap()))
            settings.saveGuideFeed(a, a, "  Germany  ")
            assertEquals(listOf(a, b), settings.guideFeeds.first())
            assertEquals("Germany", settings.guideFeedNames.first()[epgFeedScope(a)])
            assertEquals(setOf(epgFeedScope(a)), settings.playlistGuideSelections.first()[id])
            settings.saveGuideFeed(a, c, "Germany")
            assertEquals(listOf(c, b), settings.guideFeeds.first())
            assertEquals(setOf(epgFeedScope(c)), settings.playlistGuideSelections.first()[id])
            assertFalse(settings.guideFeedNames.first().containsKey(epgFeedScope(a)))
            settings.moveGuideFeed(c, 1)
            assertEquals(listOf(b, c), settings.guideFeeds.first())
            assertEquals("Germany", settings.guideFeedNames.first()[epgFeedScope(c)])
            settings.removeGuideFeed(c)
            assertEquals(listOf(b), settings.guideFeeds.first())
            assertEquals(emptySet<String>(), settings.playlistGuideSelections.first()[id])
            assertFalse(settings.guideFeedNames.first().containsKey(epgFeedScope(c)))
            settings.addPlaylistGuide(id, a, "Custom EPG")
            assertEquals("Custom EPG", settings.guideFeedNames.first()[epgFeedScope(a)])
            assertEquals(setOf(epgFeedScope(a)), settings.playlistGuideSelections.first()[id])
        } finally {
            settings.setPlaylistGuide(id, null)
            settings.setGuideFeeds(emptyList())
        }
    }
}
