package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class LiveRemoteControlsTest {
    @Test fun liveDefaultsAreSeparateFromExtraKeys() {
        val prefs = PlaybackPreferences()
        assertEquals(RemotePressActions(RemoteBindingAction.CHANNEL_LIST, null, RemoteBindingAction.LAST_CHANNEL),
            prefs.remoteActions(RemoteButton.OK))
        assertEquals(RemoteBindingAction.NEXT_CHANNEL, prefs.remoteActions(RemoteButton.UP).single)
        assertEquals(RemoteBindingAction.PREVIOUS_CHANNEL, prefs.remoteActions(RemoteButton.DOWN).single)
        assertEquals(RemoteBindingAction.GUIDE, prefs.remoteActions(RemoteButton.LEFT).single)
        assertEquals(RemoteBindingAction.INFO, prefs.remoteActions(RemoteButton.LEFT).hold)
        assertEquals(RemoteBindingAction.OPTIONS, prefs.remoteActions(RemoteButton.RIGHT).single)
        assertEquals(RemoteBindingAction.SETTINGS, prefs.remoteActions(RemoteButton.RIGHT).hold)
        val changed = prefs.withRemoteAction(RemoteButton.OK, RemoteGesture.HOLD, null)
            .withRemoteAction(RemoteButton.LEFT, RemoteGesture.SINGLE, RemoteBindingAction.NONE)
        assertNull(changed.remoteActions(RemoteButton.OK).hold)
        assertEquals(RemoteBindingAction.NONE, changed.remoteActions(RemoteButton.LEFT).single)
        assertEquals(changed.remoteActions(RemoteButton.OK), changed.resetPlaybackOnly().remoteActions(RemoteButton.OK))
        assertEquals(prefs, changed.resetRemoteActions())
        assertEquals(RemoteBindingAction.LAST_CHANNEL,
            RemoteBindings.decodeOptional(RemoteButton.OK, RemoteGesture.HOLD, null))
        assertNull(RemoteBindings.decodeOptional(RemoteButton.OK, RemoteGesture.HOLD, "NONE"))
    }

    @Test fun channelSwitchDoesNotWaitForDoubleOrIdleTimers() {
        val g = RemoteGestures()
        val p = PlaybackPreferences()
        assertNull(g.nextDeadline())
        g.down(RemoteButton.UP, 0, p.remoteActions(RemoteButton.UP))
        assertNull(g.nextDeadline())
        assertEquals(listOf(RemoteBindingAction.NEXT_CHANNEL), g.up(RemoteButton.UP, 40))
        assertNull(g.nextDeadline())
        g.down(RemoteButton.OK, 100, p.remoteActions(RemoteButton.OK))
        assertEquals(700L, g.nextDeadline())
        assertEquals(listOf(RemoteBindingAction.LAST_CHANNEL), g.tick(700))
        assertNull(g.nextDeadline())
        assertTrue(g.up(RemoteButton.OK, 800).isEmpty())
    }

    @Test fun liveInformationDoesNotBlockKeysButInteractivePanelsDo() {
        fun accepts(modal: Boolean = false, controls: Boolean = false, seek: Boolean = false,
                    waiting: Boolean = false, terminal: Boolean = false, live: Boolean = true,
                    focused: Boolean = true, info: Boolean = true) =
            RemoteBindings.acceptsPlayerBindings(focused, modal, controls, seek, waiting, terminal, live, info)
        assertTrue(accepts())
        assertTrue(accepts(waiting = true))
        assertFalse(accepts(modal = true))
        assertFalse(accepts(controls = true))
        assertFalse(accepts(seek = true))
        assertFalse(accepts(terminal = true))
        assertFalse(accepts(focused = false))
        assertFalse(accepts(live = false))
        assertFalse(accepts(live = false, waiting = true, info = false))
    }
}
