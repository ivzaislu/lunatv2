package app.lunatv.player.ui.components

import app.lunatv.core.ChannelLogoSource
import app.lunatv.core.LogoOrigin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChannelLogoSourceTest {
    @Test fun epgPriorityDoesNotFetchPlaylistWhenEpgSucceeds() = runBlocking {
        val calls = mutableListOf<LogoOrigin>()
        val image = ChannelLogoSource.EPG_FIRST.firstAvailable {
            calls.add(it)
            "image"
        }
        assertEquals("image", image)
        assertEquals(listOf(LogoOrigin.EPG), calls)
    }

    @Test fun fallbackAndStrictModesOnlyReadAllowedOrigins() = runBlocking {
        for (policy in ChannelLogoSource.entries) {
            val calls = mutableListOf<LogoOrigin>()
            val missing = policy.firstAvailable<String> { calls.add(it); null }
            assertNull(missing)
            assertEquals(policy.origins, calls)
        }
        val calls = mutableListOf<LogoOrigin>()
        val image = ChannelLogoSource.EPG_FIRST.firstAvailable {
            calls.add(it)
            if (it == LogoOrigin.PLAYLIST) "playlist" else null
        }
        assertEquals("playlist", image)
        assertEquals(listOf(LogoOrigin.EPG, LogoOrigin.PLAYLIST), calls)
    }
}
