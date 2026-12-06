package app.lunatv.core

/**
 * Wall-clock rate of a monotonically increasing counter. Sample only after a complete
 * interval. Reset on pause, counter replacement, clock rollback or a large sampling gap.
 * Does not extrapolate the first sample or carry stale data across sessions.
 */
class CounterRate(private val minimumMs: Long = 1000L, private val maximumMs: Long = 5000L) {
    init { require(minimumMs > 0 && maximumMs >= minimumMs) }
    private var time: Long? = null
    private var count = 0L
    private var rate: Double? = null
    fun reset() { time = null; count = 0; rate = null }
    fun sample(nowMs: Long, total: Long?): Double? {
        if (total == null || total < 0 || nowMs < 0) { reset(); return null }
        val before = time
        if (before == null || nowMs < before || nowMs - before > maximumMs || total < count) {
            time = nowMs; count = total; rate = null
            return null
        }
        val elapsed = nowMs - before
        if (elapsed < minimumMs) return rate
        rate = (total - count).toDouble() * 1000.0 / elapsed
        time = nowMs
        count = total
        return rate
    }
}
