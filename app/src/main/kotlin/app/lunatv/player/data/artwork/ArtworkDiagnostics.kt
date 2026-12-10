package app.lunatv.player.data.artwork

internal enum class ArtworkFailure { HTTP, NETWORK, REJECTED }

/** Never use data-class toString for an HTTP response or retain the payload in diagnostics. */
internal class ArtworkFetchResult(val bytes: ByteArray? = null, val failure: ArtworkFailure? = null,
                                 val diskTtlMs: Long = 0L)
internal enum class LogoEvent { NO_URL, CACHE_HIT, DISK_HIT, NEGATIVE_HIT, LOADED, HTTP, NETWORK, REJECTED, DECODE }
internal enum class LogoSource { PLAYLIST, EPG }

/** Constant-size, in-memory session counters. No channel names, IDs, URL or bitmap references.
 * These are attempts/events, not a count of unique channels. */
internal class ArtworkDiagnostics {
    private val lock = Any()
    private val counts = Array(LogoSource.entries.size) { LongArray(LogoEvent.entries.size) }

    fun event(source: LogoSource?, event: LogoEvent) {
        if (source == null) return
        synchronized(lock) { counts[source.ordinal][event.ordinal]++ }
    }

    fun snapshot(source: LogoSource): Map<LogoEvent, Long> = synchronized(lock) {
        LogoEvent.entries.associateWith { counts[source.ordinal][it.ordinal] }
    }

    fun reset() = synchronized(lock) { counts.forEach { it.fill(0L) } }
}

/** Session event counts, not unique images. Count only successful RAM returns,
 * actual transport starts and completed bitmap decode attempts. No image keys. */
internal enum class ArtworkWork { RAM_RETURN, HTTP_START, DECODE_ATTEMPT, DECODE_SUCCESS, DECODE_MS }
internal class ArtworkWorkCounters {
    private val values = Array(2) { java.util.concurrent.atomic.AtomicLongArray(ArtworkWork.entries.size) }
    fun add(live: Boolean, event: ArtworkWork, amount: Long = 1L) {
        values[if (live) 0 else 1].addAndGet(event.ordinal, amount)
    }
    fun snapshot(live: Boolean): ArtworkWorkSnapshot {
        val row = values[if (live) 0 else 1]
        fun count(event: ArtworkWork) = row.get(event.ordinal)
        return ArtworkWorkSnapshot(count(ArtworkWork.RAM_RETURN), count(ArtworkWork.HTTP_START),
            count(ArtworkWork.DECODE_ATTEMPT), count(ArtworkWork.DECODE_SUCCESS), count(ArtworkWork.DECODE_MS))
    }
}
internal data class ArtworkWorkSnapshot(val ramReturns: Long = 0, val httpStarts: Long = 0,
    val decodeAttempts: Long = 0, val decodeSuccesses: Long = 0, val decodeMs: Long = 0)

internal data class ArtworkCacheUsage(val bytes: Int, val maxBytes: Int,
                                      val diskBytes: Long = 0L, val diskMaxBytes: Long = 0L,
                                      val diskHits: Long = 0L, val networkRequests: Long = 0L,
                                      val live: ArtworkWorkSnapshot = ArtworkWorkSnapshot(),
                                      val vod: ArtworkWorkSnapshot = ArtworkWorkSnapshot())
