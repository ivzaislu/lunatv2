package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ExtraRemoteButtonsTest {
    @Test fun newDefaultsDoNotAssignColorsOrStealPrimaryKeys() {
        val p = PlaybackPreferences()
        for (button in listOf(RemoteButton.RED, RemoteButton.GREEN, RemoteButton.YELLOW, RemoteButton.BLUE)) {
            assertEquals(RemotePressActions(RemoteBindingAction.NONE, null, null), p.remoteActions(button))
            assertEquals(RemoteBindingAction.NONE, RemoteBindings.decode(button, "future_invalid"))
        }
        assertEquals(RemoteBindingAction.AUDIO, p.remoteActions(RemoteButton.AUDIO).single)
        assertEquals(RemoteBindingAction.SUBTITLES, p.remoteActions(RemoteButton.SUBTITLES).single)
        assertEquals(RemoteBindingAction.OPTIONS, p.remoteActions(RemoteButton.MENU).single)
        assertEquals(RemoteBindingAction.INFO, p.remoteActions(RemoteButton.INFO).single)
    }
    @Test fun eachGestureIsIndependentAndResetPreservesPlaybackSettings() {
        val original = PlaybackPreferences(quality = VideoQuality.HD, autoFrameRate = true)
        val changed = original
            .withRemoteAction(RemoteButton.RED, RemoteGesture.SINGLE, RemoteBindingAction.PLAY_PAUSE)
            .withRemoteAction(RemoteButton.RED, RemoteGesture.DOUBLE, RemoteBindingAction.AUDIO)
            .withRemoteAction(RemoteButton.BLUE, RemoteGesture.HOLD, RemoteBindingAction.SUBTITLES)
            .withRemoteAction(RemoteButton.MENU, RemoteGesture.HOLD, RemoteBindingAction.STATISTICS)
        assertEquals(RemoteBindingAction.NONE, original.remoteActions(RemoteButton.RED).single)
        assertEquals(RemotePressActions(RemoteBindingAction.PLAY_PAUSE, RemoteBindingAction.AUDIO, null), changed.remoteActions(RemoteButton.RED))
        assertEquals(RemoteBindingAction.SUBTITLES, changed.remoteActions(RemoteButton.BLUE).hold)
        assertEquals(original, changed.resetRemoteActions())
        assertNull(changed.withRemoteAction(RemoteButton.BLUE, RemoteGesture.HOLD, null).remoteActions(RemoteButton.BLUE).hold)
    }
    @Test fun differentColorsNeverProduceADoubleAndCanceledHoldCanRestart() {
        val g = RemoteGestures()
        val a = RemotePressActions(RemoteBindingAction.INFO, RemoteBindingAction.AUDIO, RemoteBindingAction.SUBTITLES)
        g.down(RemoteButton.RED, 0, a); g.up(RemoteButton.RED, 10)
        assertEquals(listOf(a.single), g.down(RemoteButton.BLUE, 100, a))
        g.up(RemoteButton.BLUE, 120)
        assertEquals(listOf(a.single), g.tick(420))
        g.down(RemoteButton.BLUE, 1000, a)
        g.cancel() // focus lost or fresh down after a lost up
        assertTrue(g.tick(2000).isEmpty())
        g.down(RemoteButton.BLUE, 2100, a)
        assertEquals(listOf(a.hold), g.tick(2700))
        assertTrue(g.up(RemoteButton.BLUE, 2800).isEmpty())
    }
}
