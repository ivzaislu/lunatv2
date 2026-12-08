package app.lunatv.core

/** Cooperative stall detection: productive work may exceed the old absolute deadline. */
internal class XmltvProgressWatchdog(
    private val idleMs: Long,
    private val clockNs: () -> Long = System::nanoTime
) {
    private var lastProgress = clockNs()
    fun check() {
        if (clockNs() - lastProgress >= idleMs * 1_000_000L)
            throw XmltvLoadException(XmltvFailure.TIMEOUT)
    }
    fun progress() {
        check()
        lastProgress = clockNs()
    }
}
