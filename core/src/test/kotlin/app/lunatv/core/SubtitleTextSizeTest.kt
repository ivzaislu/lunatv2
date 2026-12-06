package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class SubtitleTextSizeTest {
    @Test fun oldUnknownAndResetSettingsPreservePreviousRendering() {
        assertEquals(SubtitleTextSize.NORMAL, SubtitleTextSize.fromStoredName(null))
        assertEquals(SubtitleTextSize.NORMAL, SubtitleTextSize.fromStoredName("corrupt_or_future"))
        assertTrue(PlaybackPreferences().subtitleTextSize.preserveEmbeddedFontSizes)
        assertEquals(1f, PlaybackPreferences().subtitleTextSize.scale, 0f)
        for (size in SubtitleTextSize.entries) assertEquals(size, SubtitleTextSize.fromStoredName(size.name))
    }
    @Test fun overridesAreBoundedAndOnlyNormalUsesAuthoredFontSizes() {
        val baseFraction = 0.0533f // Media3 1.5.1 default, for reference-height checks
        for (size in SubtitleTextSize.entries) {
            assertTrue(size.scale.isFinite())
            assertTrue(size.scale in 0.75f..1.5f)
            assertEquals(size == SubtitleTextSize.NORMAL, size.preserveEmbeddedFontSizes)
            val fraction = baseFraction * size.scale
            assertTrue(fraction > 0 && fraction < 1)
            assertEquals((fraction * 1080) / (fraction * 720), 1.5f, 0.0001f)
        }
        assertTrue(SubtitleTextSize.LARGE.scale > SubtitleTextSize.NORMAL.scale)
        assertTrue(SubtitleTextSize.SMALL.scale < SubtitleTextSize.NORMAL.scale)
    }
    @Test fun unrelatedUpdatesKeepSubtitleSizeAndPlaybackResetReturnsDefault() {
        val configured = PlaybackPreferences(subtitleTextSize = SubtitleTextSize.LARGE)
        assertEquals(SubtitleTextSize.LARGE, configured.copy(quality = VideoQuality.HD).normalized().subtitleTextSize)
        assertEquals(SubtitleTextSize.LARGE, configured.resetRemoteActions().subtitleTextSize)
        assertEquals(SubtitleTextSize.NORMAL, PlaybackPreferences().subtitleTextSize)
    }
}
