package app.lunatv.core

enum class ConfirmAction { OPEN, CONTEXT }

/** One action per completed press; autorepeat never launches another item. */
class ConfirmPress(private val holdMs: Long = 600L) {
    private var code: Int? = null
    private var started = 0L
    fun down(key: Int, at: Long, repeated: Boolean) {
        if (repeated || code == key) return
        code = key
        started = at
    }
    fun up(key: Int, at: Long, canceled: Boolean): ConfirmAction? {
        if (code != key) return null
        code = null
        if (canceled || at < started) return null
        return if (at - started >= holdMs) ConfirmAction.CONTEXT else ConfirmAction.OPEN
    }
    fun cancel() { code = null }
}
