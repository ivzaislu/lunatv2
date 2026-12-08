package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test
class AppearancePreferencesTest {
    @Test fun logoSourceDefaultsAndNormalizesWithoutChangingPreference() {
        assertEquals(ChannelLogoSource.PLAYLIST_FIRST, AppearancePreferences().channelLogoSource)
        assertEquals(ChannelLogoSource.PLAYLIST_FIRST, ChannelLogoSource.fromStored(null))
        assertEquals(ChannelLogoSource.PLAYLIST_FIRST, ChannelLogoSource.fromStored("invalid"))
        for (source in ChannelLogoSource.entries) {
            assertEquals(source, ChannelLogoSource.fromStored(source.name))
            assertEquals(source, AppearancePreferences(channelLogoSource = source).normalized().channelLogoSource)
        }
    }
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
    @Test fun previewModePreservesLegacyDefaultsAndNormalizesDelay() {
        assertEquals(PreviewMode.MANUAL, AppearancePreferences().previewMode)
        assertEquals(PreviewMode.OFF, AppearancePreferences(previewEnabled = false).previewMode)
        val automatic = AppearancePreferences().withPreviewMode(PreviewMode.AUTOMATIC)
        assertEquals(PreviewMode.AUTOMATIC, automatic.previewMode)
        assertEquals(1500, automatic.copy(previewDelayMs = -1).normalized().previewDelayMs)
        assertFalse(automatic.withPreviewMode(PreviewMode.OFF).previewAutomatic)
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
