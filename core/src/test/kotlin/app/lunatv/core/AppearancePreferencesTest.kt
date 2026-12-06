package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test
class AppearancePreferencesTest {
    @Test fun normalizesDensityWithoutLosingDisplayFlags() {
        val p = AppearancePreferences(99, false, false, false, false).normalized()
        assertEquals(8, p.posterColumns)
        assertFalse(p.showYear)
        assertFalse(p.showRating)
        assertFalse(p.showChannelLogos)
        assertFalse(p.previewEnabled)
        assertTrue(AppearancePreferences().previewEnabled)
        assertEquals(5, AppearancePreferences(1).normalized().posterColumns)
    }
    @Test fun resettingPlaybackPreservesRemoteAssignments() {
        val p = PlaybackPreferences(buffer = BufferProfile.FAST, autoFrameRate = true,
            menuAction = RemoteBindingAction.SETTINGS,
            infoHoldAction = RemoteBindingAction.AUDIO).withRemoteAction(RemoteButton.RED, RemoteGesture.DOUBLE, RemoteBindingAction.SETTINGS)
        val reset = p.resetPlaybackOnly()
        assertEquals(BufferProfile.BALANCED, reset.buffer)
        assertFalse(reset.autoFrameRate)
        RemoteButton.entries.forEach { assertEquals(p.remoteActions(it), reset.remoteActions(it)) }
    }
}
