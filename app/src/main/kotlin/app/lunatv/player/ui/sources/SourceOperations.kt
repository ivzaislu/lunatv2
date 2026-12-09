package app.lunatv.player.ui.sources

import app.lunatv.core.Connection
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One app-owned coordinator shared by TV and LAN. Calls to start/cancel/invalidate are
 * confined to the scope's dispatcher (production: Main). The mutation lease is held
 * across suspension. A cancelled operation is not replaced until its worker and
 * staging cleanup have finished. No network work starts in the background by itself.
 */
internal class SourceOperations(
    private val scope: CoroutineScope,
    private val checks: SourceCheckController,
    private val sources: suspend () -> List<Source>,
    private val import: suspend (Source, Connection) -> PlaylistCounts,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val onCanceled: (String) -> Unit = {}
) {
    val states = checks.states
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableMutating = MutableStateFlow(false)
    val mutating = mutableMutating.asStateFlow()
    private val mutableBatch = MutableStateFlow(false)
    val updatingAll = mutableBatch.asStateFlow()
    private val mutableLastSource = MutableStateFlow<String?>(null)
    val lastSource = mutableLastSource.asStateFlow()
    private val mutableStorageFailed = MutableStateFlow(false)
    val storageFailed = mutableStorageFailed.asStateFlow()
    private var active: Job? = null

    private fun supported(source: Source, mode: CheckMode) =
        source.enabled && source.kind in setOf(SourceKind.M3U, SourceKind.XTREAM, SourceKind.STALKER) &&
            (mode != CheckMode.IMPORT || source.loadLive)

    private fun begin(batch: Boolean, sourceId: String? = null, mode: CheckMode = CheckMode.IMPORT,
                      work: suspend () -> Unit): Boolean {
        if (mutableBusy.value) return false
        mutableBusy.value = true
        mutableBatch.value = batch
        mutableLastSource.value = sourceId
        mutableStorageFailed.value = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                mutableStorageFailed.value = true
                mutableLastSource.value?.let { checks.storageFailure(it, mode) }
            }
        }
        active = job
        job.invokeOnCompletion {
            scope.launch {
                if (active === job) {
                    active = null
                    mutableBatch.value = false
                    mutableBusy.value = false
                }
            }
        }
        job.start()
        return true
    }

    private suspend fun runOne(source: Source, mode: CheckMode) {
        val current = sources().firstOrNull { it.id == source.id && it.kind == source.kind && supported(it, mode) }
            ?: run { checks.storageFailure(source.id, mode); return }
        mutableLastSource.value = current.id
        val job = checks.start(current, mode) { connection -> import(current, connection) } ?: return
        try { job.join() }
        finally {
            if (!currentCoroutineContext().isActive) {
                checks.cancel()
                withContext(NonCancellable) { job.join() }
                onCanceled(current.id)
            }
        }
    }

    fun start(source: Source, mode: CheckMode = if (source.loadLive) CheckMode.IMPORT else CheckMode.CHECK): Boolean {
        if (!supported(source, mode)) return false
        return begin(false, source.id, mode) { runOne(source, mode) }
    }

    fun updateAll(): Boolean = begin(true) {
        mutableLastSource.value = null
        for (source in sources().filter { supported(it, CheckMode.IMPORT) }) {
            currentCoroutineContext().ensureActive()
            runOne(source, CheckMode.IMPORT)
        }
    }

    fun cancel(sourceId: String? = null): Boolean {
        val job = active?.takeIf { it.isActive } ?: return false
        if (sourceId != null && (updatingAll.value || lastSource.value != sourceId)) return false
        job.cancel()
        return true
    }

    fun invalidate(id: String) {
        checks.invalidate(id)
        if (mutableLastSource.value == id) mutableLastSource.value = null
    }

    suspend fun <T> mutate(startAfter: (T) -> Source? = { null }, action: suspend () -> T): T =
        withContext(dispatcher) {
            require(!mutableBusy.value) { "Source operation in progress" }
            mutableBusy.value = true
            mutableMutating.value = true
            val result = try { action() }
            finally {
                mutableMutating.value = false
                mutableBusy.value = false
            }
            startAfter(result)?.let { start(it) }
            result
        }
}
