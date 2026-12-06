package app.lunatv.core

import kotlin.math.abs
import kotlin.math.roundToInt

data class DisplayMode(val id: Int, val width: Int, val height: Int, val hz: Float)

/** Strict integral cadence, preserving fractional NTSC rates and physical resolution. */
object DisplayCadence {
    fun valid(fps: Float) = fps.isFinite() && fps in 15f..120f

    fun choose(fps: Float, current: DisplayMode, supported: List<DisplayMode>): DisplayMode? {
        if (!valid(fps)) return null
        fun compatible(mode: DisplayMode): Boolean {
            if (mode.width != current.width || mode.height != current.height || !mode.hz.isFinite() || mode.hz <= 0f) return false
            val multiple = (mode.hz / fps).roundToInt()
            return multiple in 1..8 && abs(mode.hz - fps * multiple) <= mode.hz * 0.0006f
        }
        val candidates = supported.filter(::compatible)
        return candidates.firstOrNull { it.id == current.id }
            ?: candidates.sortedWith(compareBy<DisplayMode> { if (it.hz >= 48f) 0 else 1 }.thenBy { it.hz }).firstOrNull()
    }
}

/** Declared FPS must remain consistent for five seconds of actual playback.
 * Unknown/variable FPS is deliberately left alone; no inference from file names or resolution. */
class StableCadence {
    private var candidate: Float? = null
    private var since = 0L
    fun reset() { candidate = null }
    fun sample(nowMs: Long, fps: Float?): Float? {
        if (fps == null || !DisplayCadence.valid(fps)) { reset(); return null }
        val previous = candidate
        if (previous == null || abs(previous - fps) > 0.01f) {
            candidate = fps
            since = nowMs
            return null
        }
        return candidate.takeIf { nowMs - since >= 5_000L }
    }
}

/** A reversible lease on a window preference; external changes are never overwritten. */
class DisplayPreferenceLease {
    private var original: Int? = null
    var requested: Int? = null
        private set
    fun request(currentPreference: Int, next: Int) {
        if (original == null) original = currentPreference
        requested = next
    }
    fun release(currentPreference: Int, originalStillSupported: (Int) -> Boolean): Int? {
        val saved = original ?: return null
        val owns = currentPreference == requested
        original = null
        requested = null
        return if (!owns) null else saved.takeIf { it == 0 || originalStillSupported(it) } ?: 0
    }
}
