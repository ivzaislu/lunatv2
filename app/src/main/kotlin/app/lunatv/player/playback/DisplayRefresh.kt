package app.lunatv.player.playback

import android.app.Activity
import android.os.Build
import app.lunatv.core.DisplayCadence
import app.lunatv.core.DisplayPreferenceLease
import app.lunatv.core.DisplayMode
import app.lunatv.core.StableCadence

/** Owns only the window preference it changes. The OS may decline any requested mode. */
class DisplayRefresh(private val activity: Activity) {
    private val stability = StableCadence()
    private val lease = DisplayPreferenceLease()
    private var displayId: Int? = null
    private var originalMode: DisplayMode? = null

    private fun display() = if (Build.VERSION.SDK_INT >= 30) activity.display
        else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay

    fun update(enabled: Boolean, state: SessionState) {
        if (!enabled || state.stage == ConnectionStage.FINISHED) { restore(); return }
        if (state.stage != ConnectionStage.ACTIVE || state.playback.phase != PlayPhase.PLAYING ||
            !state.playback.playbackExpected) { stability.reset(); return }
        val fps = stability.sample(System.nanoTime() / 1_000_000L, state.playback.frameRate) ?: return
        val display = display() ?: return
        val current = display.mode.let { DisplayMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val baseline = originalMode
        if (baseline != null && (displayId != display.displayId || baseline.width != current.width || baseline.height != current.height)) {
            restore() // HDMI/display changes invalidate all previous mode IDs.
            return
        }
        val modes = display.supportedModes.map { DisplayMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val selected = DisplayCadence.choose(fps, current, modes) ?: return
        if (selected.id == current.id || selected.id == lease.requested) return
        if (originalMode == null) {
            originalMode = current
            displayId = display.displayId
        }
        lease.request(activity.window.attributes.preferredDisplayModeId, selected.id)
        activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = selected.id }
    }

    /** Restore the exact previous preference, including 0 (system/user choice), on every exit. */
    fun restore() {
        stability.reset()
        val display = display()
        val restored = lease.release(activity.window.attributes.preferredDisplayModeId) { previous ->
            display != null && display.displayId == displayId && display.supportedModes.any { it.modeId == previous }
        }
        if (restored != null) {
            activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = restored }
        }
        originalMode = null
        displayId = null
    }
}
