package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class RemoteGesturesTest {
    private val actions = RemotePressActions(RemoteBindingAction.OPTIONS, RemoteBindingAction.STATISTICS, RemoteBindingAction.INFO)
    @Test fun singleWaitsOnlyForConfiguredDouble() {
        val g = RemoteGestures()
        assertTrue(g.down(RemoteButton.MENU, 0, actions).isEmpty())
        assertTrue(g.up(RemoteButton.MENU, 50).isEmpty())
        assertTrue(g.tick(349).isEmpty())
        assertEquals(listOf(actions.single), g.tick(350))
        assertTrue(g.tick(999).isEmpty())
        g.down(RemoteButton.MENU, 1000, actions.copy(double = null))
        assertEquals(listOf(actions.single), g.up(RemoteButton.MENU, 1050))
    }
    @Test fun doubleSuppressesBothSinglesAndNativeRepeat() {
        val g = RemoteGestures()
        g.down(RemoteButton.MENU, 0, actions); g.up(RemoteButton.MENU, 50)
        g.down(RemoteButton.MENU, 200, actions)
        assertTrue(g.down(RemoteButton.MENU, 250, actions).isEmpty())
        assertEquals(listOf(actions.double), g.up(RemoteButton.MENU, 260))
        assertTrue(g.tick(2000).isEmpty())
    }
    @Test fun holdFiresOnceBeforeReleaseAndSuppressesSingle() {
        val g = RemoteGestures()
        g.down(RemoteButton.INFO, 0, actions)
        assertTrue(g.tick(599).isEmpty())
        assertEquals(listOf(actions.hold), g.tick(600))
        assertTrue(g.tick(900).isEmpty())
        assertTrue(g.up(RemoteButton.INFO, 1000).isEmpty())
        assertTrue(g.tick(2000).isEmpty())
    }
    @Test fun canceledPressAndPendingSingleNeverFire() {
        val g = RemoteGestures()
        g.down(RemoteButton.MENU, 0, actions); g.up(RemoteButton.MENU, 10)
        g.cancel()
        assertTrue(g.tick(1000).isEmpty())
        g.down(RemoteButton.INFO, 2000, actions); g.cancel()
        assertTrue(g.up(RemoteButton.INFO, 3000).isEmpty())
        assertTrue(g.tick(4000).isEmpty())
    }
    @Test fun lateSecondPressIsTwoSinglesAndKeysDoNotFormDouble() {
        val g = RemoteGestures()
        g.down(RemoteButton.MENU, 0, actions); g.up(RemoteButton.MENU, 10)
        assertEquals(listOf(actions.single), g.down(RemoteButton.MENU, 311, actions))
        g.up(RemoteButton.MENU, 320)
        assertEquals(listOf(actions.single), g.down(RemoteButton.INFO, 400, actions))
        g.up(RemoteButton.INFO, 420)
        assertEquals(listOf(actions.single), g.tick(720))
    }
    @Test fun assignmentsAreIndependentAndOldDefaultsDisableExtraGestures() {
        val p = PlaybackPreferences()
        assertNull(p.remoteActions(RemoteButton.INFO).hold)
        assertNull(p.remoteActions(RemoteButton.MENU).double)
        val changed = p.withRemoteAction(RemoteButton.MENU, RemoteGesture.DOUBLE, RemoteBindingAction.STATISTICS)
        assertEquals(RemoteBindingAction.STATISTICS, changed.remoteActions(RemoteButton.MENU).double)
        assertEquals(p.remoteActions(RemoteButton.INFO), changed.remoteActions(RemoteButton.INFO))
        assertNull(changed.withRemoteAction(RemoteButton.MENU, RemoteGesture.DOUBLE, null).remoteActions(RemoteButton.MENU).double)
    }
}
