package app.lunatv.core

enum class RemoteGesture { SINGLE, DOUBLE, HOLD }
data class RemotePressActions(val single: RemoteBindingAction, val double: RemoteBindingAction?, val hold: RemoteBindingAction?)

/** Monotonic time, one physical press at a time. Never emits single together with hold/double. */
class RemoteGestures {
    private data class Press(val button: RemoteButton, val at: Long, val actions: RemotePressActions, val second: Boolean, var held: Boolean = false)
    private data class Pending(val button: RemoteButton, val until: Long, val actions: RemotePressActions)
    private var press: Press? = null
    private var pending: Pending? = null
    fun cancel() { press = null; pending = null }

    /** No wake-ups while idle; only a configured hold or pending double needs a timer. */
    fun nextDeadline(): Long? {
        val hold = press?.takeIf { !it.held && it.actions.hold != null }?.let { it.at + 600L }
        val single = pending?.until
        return when {
            hold == null -> single
            single == null -> hold
            else -> minOf(hold, single)
        }
    }
    fun down(button: RemoteButton, now: Long, actions: RemotePressActions): List<RemoteBindingAction> {
        if (press != null) return emptyList() // native repeat
        val out = tick(now).toMutableList()
        val previous = pending
        val second = previous?.button == button
        if (previous != null && !second) out.add(previous.actions.single)
        pending = null
        press = Press(button, now, actions, second)
        return out
    }
    fun up(button: RemoteButton, now: Long): List<RemoteBindingAction> {
        val p = press ?: return emptyList()
        if (p.button != button) return emptyList()
        val out = tick(now).toMutableList()
        press = null
        if (p.held) return out
        if (p.second && p.actions.double != null) out.add(p.actions.double)
        else if (p.actions.double == null) out.add(p.actions.single)
        else pending = Pending(button, now + 300L, p.actions)
        return out
    }
    fun tick(now: Long): List<RemoteBindingAction> {
        val out = mutableListOf<RemoteBindingAction>()
        val p = press
        if (p != null && !p.held && p.actions.hold != null && now - p.at >= 600L) {
            p.held = true
            out.add(p.actions.hold)
        }
        val waiting = pending
        if (waiting != null && now >= waiting.until) {
            pending = null
            out.add(waiting.actions.single)
        }
        return out
    }
}

fun PlaybackPreferences.remoteActions(button: RemoteButton): RemotePressActions = when (button) {
    RemoteButton.MENU -> RemotePressActions(menuAction, menuDoubleAction, menuHoldAction)
    RemoteButton.INFO -> RemotePressActions(infoAction, infoDoubleAction, infoHoldAction)
    else -> extraRemoteActions[button] ?: button.defaults
}

fun PlaybackPreferences.withRemoteAction(button: RemoteButton, gesture: RemoteGesture, action: RemoteBindingAction?): PlaybackPreferences {
    if (button != RemoteButton.MENU && button != RemoteButton.INFO) {
        val current = remoteActions(button)
        val next = when (gesture) {
            RemoteGesture.SINGLE -> current.copy(single = action ?: button.defaultAction)
            RemoteGesture.DOUBLE -> current.copy(double = action)
            RemoteGesture.HOLD -> current.copy(hold = action)
        }
        return copy(extraRemoteActions = extraRemoteActions + (button to next))
    }
    return when (gesture) {
        RemoteGesture.SINGLE -> if (button == RemoteButton.MENU) copy(menuAction = action ?: button.defaultAction) else copy(infoAction = action ?: button.defaultAction)
        RemoteGesture.DOUBLE -> if (button == RemoteButton.MENU) copy(menuDoubleAction = action) else copy(infoDoubleAction = action)
        RemoteGesture.HOLD -> if (button == RemoteButton.MENU) copy(menuHoldAction = action) else copy(infoHoldAction = action)
    }
}

fun PlaybackPreferences.resetRemoteActions() = copy(
    menuAction = RemoteButton.MENU.defaultAction, infoAction = RemoteButton.INFO.defaultAction,
    menuDoubleAction = null, menuHoldAction = null, infoDoubleAction = null, infoHoldAction = null,
    extraRemoteActions = emptyMap()
)
