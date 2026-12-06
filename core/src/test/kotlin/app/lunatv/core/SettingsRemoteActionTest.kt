package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class SettingsRemoteActionTest {
    @Test fun settingsActionUsesExistingPersistedNameAndGestureMapping() {
        assertEquals(RemoteBindingAction.SETTINGS, RemoteBindings.decode(RemoteButton.RED, "SETTINGS"))
        val prefs = PlaybackPreferences().withRemoteAction(RemoteButton.RED, RemoteGesture.DOUBLE, RemoteBindingAction.SETTINGS)
        val gestures = RemoteGestures()
        val actions = prefs.remoteActions(RemoteButton.RED)
        assertTrue(gestures.down(RemoteButton.RED, 0, actions).isEmpty())
        assertTrue(gestures.up(RemoteButton.RED, 50).isEmpty())
        assertTrue(gestures.down(RemoteButton.RED, 100, actions).isEmpty())
        assertEquals(listOf(RemoteBindingAction.SETTINGS), gestures.up(RemoteButton.RED, 150))
        assertTrue(gestures.tick(1000).isEmpty())
    }
    @Test fun defaultMenuStillUsesPlayerOptions() {
        assertEquals(RemoteBindingAction.OPTIONS, PlaybackPreferences().remoteActions(RemoteButton.MENU).single)
    }
}
