package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test

class RemotePolicyTest {
    @Test fun backHidesControlsFirst() {
        assertEquals(RemoteAction.HIDE_OSD, RemotePolicy.action(RemoteKey.BACK, true, true))
        assertEquals(RemoteAction.EXIT, RemotePolicy.action(RemoteKey.BACK, false, true))
    }
    @Test fun directionsRemainAvailableForFocusWhenVisible() {
        assertEquals(RemoteAction.PASS, RemotePolicy.action(RemoteKey.LEFT, true, true))
        assertEquals(RemoteAction.PASS, RemotePolicy.action(RemoteKey.OK, true, false))
    }
    @Test fun seekOnlyWhenSupported() {
        assertEquals(RemoteAction.SEEK_FORWARD, RemotePolicy.action(RemoteKey.RIGHT, false, true))
        assertEquals(RemoteAction.SHOW_OSD, RemotePolicy.action(RemoteKey.RIGHT, false, false))
    }
    @Test fun osdBounds() {
        assertEquals(50, PlaybackPreferences(osdOpacity = 0).normalized().osdOpacity)
        assertEquals(100, PlaybackPreferences(osdOpacity = 200).normalized().osdOpacity)
    }
}
