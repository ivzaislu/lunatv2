package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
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
class GroupSettingsTest {
    @Test fun hiddenChannelsPersistAndAreIndependentOfGroupsAndOtherSources() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val settings = SettingsRepository(context)
        val id = "channel-visibility-test"
        val other = "channel-visibility-other"
        val channel = PlaylistIdentity.digest("channel", id)
        val group = PlaylistIdentity.digest("group", id)
        try {
            settings.removePlaylistGroups(id)
            settings.removePlaylistGroups(other)
            settings.updatePlaylistGroups(id) { it.setChannelVisible(channel, false).setVisible(group, false) }
            val reopened = SettingsRepository(context)
            assertFalse(reopened.playlistGroups.first().getValue(id).channelVisible(channel))
            assertTrue((reopened.playlistGroups.first()[other] ?: PlaylistGroupPolicy()).channelVisible(channel))
            reopened.updatePlaylistGroups(id) { it.setAll(listOf(group), true) }
            val policy = reopened.playlistGroups.first().getValue(id)
            assertTrue(policy.visible(group))
            assertFalse(policy.channelVisible(channel))
            reopened.updatePlaylistGroups(id) { it.setChannelVisible(channel, true) }
            assertTrue(settings.playlistGroups.first().getValue(id).channelVisible(channel))
        } finally {
            settings.removePlaylistGroups(id)
            settings.removePlaylistGroups(other)
        }
    }

    @Test fun prefixTogglesPersistIndependentlyAndRetainChildChoices() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val settings = SettingsRepository(context)
        val id = "prefix-regression-test"
        val movie = vodGroupId(id, MediaKind.MOVIE, "1")
        try {
            settings.removePlaylistGroups(id)
            settings.updatePlaylistGroups(id) { it.setPrefix("US", false) }
            settings.updateVodGroups(id, MediaKind.MOVIE) { it.setVisible(movie, false).setPrefix("DE", false) }
            settings.updateVodGroups(id, MediaKind.SERIES) { it.setPrefix("RU", false) }
            val reopened = SettingsRepository(context)
            val tv = reopened.playlistGroups.first().getValue(id)
            val vod = reopened.vodGroupPolicies.first()
            assertFalse(tv.visible("future", "|US| News"))
            assertTrue(tv.visible("future", "DE: News"))
            assertFalse(vod.getValue(MediaKind.MOVIE to id).visible("future", "[DE] Film"))
            assertFalse(vod.getValue(MediaKind.MOVIE to id).visible("future", "GERMAN NETFLIX"))
            assertFalse(vod.getValue(MediaKind.MOVIE to id).visible("future", "DE • KINO"))
            assertTrue(tv.visible("future", "DE • NEWS"))
            assertTrue(vod.getValue(MediaKind.MOVIE to id).visible("future", "RU: Film"))
            assertFalse(vod.getValue(MediaKind.SERIES to id).visible("future", "RU - Series"))
            reopened.updateVodGroups(id, MediaKind.MOVIE) { it.setPrefix("DE", true) }
            val moviePolicy = settings.vodGroupPolicies.first().getValue(MediaKind.MOVIE to id)
            assertFalse(moviePolicy.visible(movie, "DE: Film"))
            assertTrue(moviePolicy.visible("future", "DE: Film"))
            assertTrue(moviePolicy.visible("future", "DE • KINO"))
            assertFalse(moviePolicy.visible(movie, "DE • ANIME"))
            assertFalse(settings.vodGroupPolicies.first().getValue(MediaKind.SERIES to id).prefixEnabled("RU"))
        } finally { settings.removePlaylistGroups(id) }
    }
}
