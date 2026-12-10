package app.lunatv.player.ui.sources

import app.lunatv.player.data.CatalogImportLimit
import app.lunatv.player.data.Diagnostics
import app.lunatv.player.data.DiagnosticEvent
import app.lunatv.player.data.DiagnosticField
import app.lunatv.player.data.CatalogStorageFailure
import app.lunatv.player.data.StaleCatalogImport
import app.lunatv.core.Connection
import app.lunatv.core.M3uHttpLoader
import app.lunatv.core.M3uLoadException
import app.lunatv.core.M3uLoadFailure
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import app.lunatv.core.ProviderException
import app.lunatv.core.ProviderFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

internal enum class CheckMode { CHECK, IMPORT }
internal enum class CheckPhase { CHECKING, VERIFIED, PARTIAL, ERROR }
internal enum class CheckFailure { STORAGE, ACCESS, NETWORK, PLAYLIST, LIMIT }
internal data class PlaylistCounts(val entries: Int, val skipped: Int, val unsupported: Int, val partial: Boolean = false) {
    init { require(entries > 0 && skipped >= 0 && unsupported >= 0) }
}
internal data class SourceCheck(
    val phase: CheckPhase, val counts: PlaylistCounts? = null, val failure: CheckFailure? = null,
    val mode: CheckMode = CheckMode.CHECK,
    val httpCode: Int? = null, val detail: String? = null
)

/** Counts only: never retains entry URLs, headers, EPG or catch-up templates. */
internal interface PlaylistCheckOperation {
    fun execute(): PlaylistCounts
    fun cancel()
}

internal class M3uSourceChecker(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val factory: (Connection) -> PlaylistCheckOperation = { connection ->
        val load = loader.newLoad(connection.endpoint,
            if (connection.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to connection.userAgent))
        object : PlaylistCheckOperation {
            override fun execute(): PlaylistCounts {
                val result = load.execute { /* Validation deliberately discards all catalog entries. */ }
                return PlaylistCounts(result.entries, result.skipped, result.unsupported)
            }
            override fun cancel() = load.cancel()
        }
    }
) {
    companion object { private val loader by lazy { M3uHttpLoader() } }

    suspend fun check(connection: Connection): PlaylistCounts = coroutineScope { suspendCancellableCoroutine { continuation ->
        val operation = try { factory(connection) } catch (e: Exception) {
            continuation.resumeWith(Result.failure(e))
            return@suspendCancellableCoroutine
        }
        // Register before scheduling: cancellation also interrupts a blocked HTTP read.
        continuation.invokeOnCancellation { operation.cancel() }
        launch(dispatcher) {
            if (!continuation.isActive) return@launch
            val result = try { Result.success(operation.execute()) }
                catch (e: Exception) { Result.failure(e) }
            continuation.resumeWith(result)
        }
    } }
}

/** Main-thread confined. A generation prevents late completion after cancel/edit/new check. */
internal class SourceCheckController(
    private val scope: CoroutineScope,
    private val open: suspend (String) -> Pair<Source, Connection>?,
    private val check: suspend (Connection) -> PlaylistCounts,
    private val xtreamCheck: (suspend (Connection) -> Unit)? = null,
    private val stalkerCheck: (suspend (String) -> Unit)? = null,
    private val stalkerImport: (suspend (String) -> PlaylistCounts)? = null,
    private val vportalCheck: (suspend (Connection) -> Unit)? = null,
    private val vportalSummary: (suspend (Source, Connection) -> Boolean)? = null
) {
    private val mutable = MutableStateFlow<Map<String, SourceCheck>>(emptyMap())
    val states = mutable.asStateFlow()
    private var generation = 0L
    private var job: Job? = null
    private var activeId: String? = null

    suspend fun awaitCurrent() { job?.join() }

    fun cancel() {
        generation++
        job?.cancel(); job = null
        activeId?.let { mutable.value = mutable.value - it }
        activeId = null
    }
    fun invalidate(id: String) {
        if (activeId == id) cancel()
        mutable.value = mutable.value - id
    }
    fun storageFailure(id: String, mode: CheckMode) {
        mutable.value = mutable.value + (id to SourceCheck(CheckPhase.ERROR, failure = CheckFailure.STORAGE, mode = mode))
    }
    fun start(source: Source, mode: CheckMode = CheckMode.CHECK,
              operation: suspend (Connection) -> PlaylistCounts = check): Job? {
        cancel()
        if (source.kind != SourceKind.M3U &&
            !(source.kind == SourceKind.XTREAM && xtreamCheck != null && (mode == CheckMode.CHECK || source.loadLive)) &&
            !(source.kind == SourceKind.STALKER && source.enabled &&
                (mode == CheckMode.CHECK && stalkerCheck != null ||
                    mode == CheckMode.IMPORT && source.loadLive && stalkerImport != null)) &&
            !(source.kind == SourceKind.VPORTAL && source.enabled && mode == CheckMode.CHECK && vportalCheck != null)) return null
        val token = generation
        activeId = source.id
        mutable.value = mutable.value + (source.id to SourceCheck(CheckPhase.CHECKING, mode = mode))
        val startedJob = scope.launch(start = CoroutineStart.LAZY) {
            val started = System.nanoTime()
            if (mode == CheckMode.CHECK) Diagnostics.event(DiagnosticEvent.CHECK_START)
            val result = try {
                if (source.kind == SourceKind.STALKER) {
                    if (mode == CheckMode.CHECK) {
                        checkNotNull(stalkerCheck).invoke(source.id)
                        SourceCheck(CheckPhase.VERIFIED)
                    } else {
                        val counts = checkNotNull(stalkerImport).invoke(source.id)
                        SourceCheck(if (counts.partial || counts.skipped > 0 || counts.unsupported > 0) CheckPhase.PARTIAL
                            else CheckPhase.VERIFIED, counts)
                    }
                } else {
                val saved = try { open(source.id) } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                currentCoroutineContext().ensureActive()
                if (saved == null || saved.first.kind != source.kind) {
                    SourceCheck(CheckPhase.ERROR, failure = CheckFailure.STORAGE)
                } else if (source.kind == SourceKind.XTREAM && mode == CheckMode.CHECK) {
                    checkNotNull(xtreamCheck).invoke(saved.second)
                    SourceCheck(CheckPhase.VERIFIED)
                } else if (source.kind == SourceKind.VPORTAL && mode == CheckMode.CHECK) {
                    val summary = vportalSummary
                    if (summary == null) {
                        checkNotNull(vportalCheck).invoke(saved.second)
                        SourceCheck(CheckPhase.VERIFIED)
                    } else {
                        // A valid root with incomplete category samples still
                        // verifies access; keep previous counts and report that.
                        val complete = summary(saved.first, saved.second)
                        SourceCheck(CheckPhase.VERIFIED, detail = if (complete) null else "VPORTAL_SUMMARY_INCOMPLETE")
                    }
                } else {
                    val counts = operation(saved.second)
                    SourceCheck(if (counts.partial || counts.skipped > 0 || counts.unsupported > 0) CheckPhase.PARTIAL
                        else CheckPhase.VERIFIED, counts)
                }
                }
            } catch (e: CancellationException) {
                if (mode == CheckMode.CHECK) Diagnostics.event(DiagnosticEvent.CHECK_CANCELED)
                throw e
            }
              catch (e: M3uLoadException) {
                val failure = when (e.reason) {
                    M3uLoadFailure.HTTP -> if (e.httpCode == 401 || e.httpCode == 403)
                        CheckFailure.ACCESS else CheckFailure.NETWORK
                    M3uLoadFailure.NETWORK -> CheckFailure.NETWORK
                    M3uLoadFailure.WIRE_LIMIT, M3uLoadFailure.DECODED_LIMIT -> CheckFailure.LIMIT
                    else -> CheckFailure.PLAYLIST
                }
                SourceCheck(CheckPhase.ERROR, failure = failure, httpCode = e.httpCode,
                    detail = e.parseReason?.name ?: e.reason.name)
            } catch (e: ProviderException) {
                val failure = when (e.reason) {
                    ProviderFailure.AUTHENTICATION -> CheckFailure.ACCESS
                    ProviderFailure.NETWORK, ProviderFailure.RATE_LIMIT -> CheckFailure.NETWORK
                    ProviderFailure.STORAGE -> CheckFailure.STORAGE
                    else -> CheckFailure.PLAYLIST
                }
                SourceCheck(CheckPhase.ERROR, failure = failure)
            } catch (_: CatalogImportLimit) { SourceCheck(CheckPhase.ERROR, failure = CheckFailure.LIMIT) }
              catch (_: CatalogStorageFailure) { SourceCheck(CheckPhase.ERROR, failure = CheckFailure.STORAGE) }
              catch (_: StaleCatalogImport) { SourceCheck(CheckPhase.ERROR, failure = CheckFailure.STORAGE) }
              catch (_: Exception) { SourceCheck(CheckPhase.ERROR, failure = CheckFailure.NETWORK) }
            if (mode == CheckMode.CHECK) Diagnostics.event(
                if (result.failure == null) DiagnosticEvent.CHECK_DONE else DiagnosticEvent.CHECK_FAILED,
                DiagnosticField.ENTRIES to (result.counts?.entries ?: 0).toLong(),
                DiagnosticField.HTTP_CODE to (result.httpCode ?: 0).toLong(),
                DiagnosticField.ERROR_CODE to (result.failure?.ordinal ?: -1).toLong(),
                DiagnosticField.ELAPSED_MS to (System.nanoTime() - started) / 1_000_000)
            if (generation == token) {
                mutable.value = mutable.value + (source.id to result.copy(mode = mode))
                activeId = null
                job = null
            }
        }
        job = startedJob
        startedJob.start()
        return startedJob
    }
}
