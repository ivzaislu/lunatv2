package app.lunatv.player.data

import android.util.Log

/** Closed event vocabulary and numeric metrics only; never log raw exceptions, URLs or credentials. */
internal enum class DiagnosticEvent {
    IMPORT_START, IMPORT_PROGRESS, IMPORT_PUBLISH, IMPORT_DONE, IMPORT_FAILED, IMPORT_CANCELED,
    INDEX_START, INDEX_DONE, INDEX_FAILED, INDEX_CANCELED, RESOLVE_DONE, RESOLVE_FAILED,
    CHECK_START, CHECK_DONE, CHECK_FAILED, CHECK_CANCELED,
    EPG_AUTO_POLICY, EPG_AUTO_PASS, EPG_MANUAL_REQUEST, EPG_NO_SOURCE,
    EPG_CACHE_HIT, EPG_RETRY_DEFERRED, EPG_REFRESH_START, EPG_FEED_START,
    EPG_HTTP_PROGRESS, EPG_DOWNLOAD_DONE, EPG_PARSE_PROGRESS, EPG_FEED_DONE, EPG_FEED_FAILED,
    EPG_PUBLISH, EPG_REFRESH_DONE, EPG_REFRESH_FAILED, EPG_REFRESH_CANCELED, EPG_CACHE_CLEAR, EPG_MATCH_START, EPG_MATCH_DONE, EPG_ALIAS_INDEX, EPG_BINDING_WARM, EPG_CLEANUP_DONE, EPG_CLEANUP_FAILED, EPG_FEED_CACHE_HIT, EPG_FEED_PUBLISH, EPG_MANIFEST_PUBLISH, EPG_PARTIAL_REFRESH
}
internal enum class DiagnosticField { OPERATION, ENTRIES, BYTES, ELAPSED_MS, CRYPTO_MS, STORAGE_MS, HTTP_CODE, ERROR_CODE,
    FEED, FEEDS, CHANNELS, SCANNED, SKIPPED, TOTAL_BYTES, GLOBAL, FORCE, AUTO, TTL_HOURS, HAS_CACHE, AGE_MS, DOWNLOAD_MS, PARSE_MS, EMITTED, MATCHED, UNMATCHED, EXACT, NAME, MANUAL, AMBIGUOUS, INVALID_MANUAL, FOLDED_ID, WITH_PROGRAMME, NOW_MS, FIRST_MS, LAST_MS, RELAXED, WITH_ID, TEXT_ID, ID_ALIAS, PUBLISH_MS, COUNT_MS, READY_FEEDS, FAILED_FEEDS, CACHE_HITS, CACHE_MISSES, QUEUE_WAIT_MS, WRITTEN }
internal class DiagnosticLogger(private val sink: (String) -> Unit) {
    @Volatile var enabled = false
    fun event(event: DiagnosticEvent, vararg fields: Pair<DiagnosticField, Long>) {
        if (!enabled) return
        val message = buildString {
            append(event.name)
            fields.forEach { (key, value) -> append(' '); append(key.name); append('='); append(value) }
        }
        sink(message)
    }
}
internal val Diagnostics = DiagnosticLogger { Log.i("LunaDiagnostics", it) }

/** Low-volume EPG lifecycle messages are enabled in debug and performance builds.
 * Separate tag from opt-in detailed app diagnostics; no provider URLs or titles. */
internal val EpgDiagnostics = DiagnosticLogger { Log.i("LunaEPG", it) }.apply { enabled = true }

/** Once per process graph, numeric-only time to the first non-empty live UI state.
 * These are composition milestones, not frame presentation or network benchmarks. */
internal class StartupTrace(private val clock: () -> Long, private val sink: (String) -> Unit) {
    private val started = clock()
    private val channelsMarked = java.util.concurrent.atomic.AtomicBoolean()
    private val epgMarked = java.util.concurrent.atomic.AtomicBoolean()
    fun channels(count: Int) = mark("CHANNELS_READY", count, channelsMarked)
    fun epg(count: Int) = mark("CACHED_EPG_READY", count, epgMarked)
    private fun mark(event: String, count: Int, seen: java.util.concurrent.atomic.AtomicBoolean) {
        if (count > 0 && seen.compareAndSet(false, true))
            sink("$event ELAPSED_MS=${(clock() - started).coerceAtLeast(0)} ROWS=$count")
    }
}
