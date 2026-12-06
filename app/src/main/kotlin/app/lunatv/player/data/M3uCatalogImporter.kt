package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

internal enum class ImportStage { CONNECTING, PROCESSING, PUBLISHING, DONE, FAILED }
internal data class ImportProgress(val sourceId: String, val operation: Long, val stage: ImportStage,
    val bytes: Long, val entries: Int, val elapsedMs: Long, val encryptionMs: Long, val storageMs: Long)

/** The callback writes bounded, encrypted batches; only EOF permits publication. */
internal class M3uCatalogImporter(
    private val store: CatalogStore, cipher: ConnectionCipher, private val scope: CoroutineScope,
    private val openConnection: (ConnectionRow) -> Connection = cipher::open,
    private val seal: (String, ByteArray) -> EncryptedPayload = cipher::sealBytes
) {
    val summaries = store.summaries
    private val loader by lazy { M3uHttpLoader(M3uHttpLimits(totalTimeoutMs = 300_000)) }
    private val mutableProgress = MutableStateFlow<ImportProgress?>(null)
    val progress = mutableProgress.asStateFlow()
    private val sequence = java.util.concurrent.atomic.AtomicLong()

    suspend fun import(sourceId: String): CatalogSummary = suspendCancellableCoroutine { continuation ->
        val operation = sequence.incrementAndGet()
        val started = System.nanoTime()
        var bytes = 0L
        var entries = 0
        var encryption = 0L
        var storage = 0L
        var lastUpdate = 0L
        fun snapshot(stage: ImportStage) = ImportProgress(sourceId, operation, stage, bytes, entries,
            (System.nanoTime() - started) / 1_000_000, encryption / 1_000_000, storage / 1_000_000)
        mutableProgress.value = snapshot(ImportStage.CONNECTING)
        fun report(stage: ImportStage, force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && now - lastUpdate < 250_000_000L) return
            lastUpdate = now
            val value = snapshot(stage)
            mutableProgress.update { old -> if (old?.operation == operation) value else old }
        }
        val canceled = AtomicBoolean()
        val active = AtomicReference<M3uHttpLoad?>()
        fun checkCanceled() { if (canceled.get()) throw CancellationException("Catalog import canceled") }
        continuation.invokeOnCancellation { canceled.set(true); active.get()?.cancel() }
        scope.launch(Dispatchers.IO) {
            var ticket: CatalogTicket? = null
            val result = try {
                checkCanceled()
                val current = store.begin(sourceId)
                ticket = current
                checkCanceled()
                val connection = openConnection(current.connection)
                val load = loader.newLoad(connection.endpoint,
                    if (connection.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to connection.userAgent))
                active.set(load)
                checkCanceled()
                val batch = ArrayList<CatalogEntryRow>(500)
                var batchBytes = 0L
                fun flush() {
                    if (batch.isEmpty()) return
                    checkCanceled()
                    val start = System.nanoTime()
                    store.append(current, batch)
                    storage += System.nanoTime() - start
                    batch.clear()
                    batchBytes = 0
                    report(ImportStage.PROCESSING)
                }
                val parsed = load.executeWithProgress({ received ->
                    bytes = received
                    report(ImportStage.PROCESSING)
                }) { entry ->
                    checkCanceled()
                    val ordinal = current.nextOrdinal + batch.size
                    val clear = CatalogPayload.entry(entry)
                    val start = System.nanoTime()
                    val encrypted = try { seal(current.aad(ordinal), clear) }
                        finally { clear.fill(0); encryption += System.nanoTime() - start }
                    batch.add(CatalogEntryRow(sourceId, current.generation, ordinal, encrypted.nonce, encrypted.ciphertext))
                    batchBytes += encrypted.ciphertext.size
                    entries++
                    if (batch.size >= 500 || batchBytes >= 2L * 1024 * 1024) flush()
                    report(ImportStage.PROCESSING)
                }
                flush()
                checkCanceled()
                report(ImportStage.PUBLISHING, true)
                val header = CatalogPayload.header(parsed.header)
                val encryptedHeader = try { seal(current.headerAad(), header) }
                    finally { header.fill(0) }
                if (encryptedHeader.ciphertext.size > 256 * 1024) throw CatalogImportLimit()
                val start = System.nanoTime()
                val published = store.publish(current, parsed.entries, parsed.skipped, parsed.unsupported,
                    encryptedHeader, ::checkCanceled)
                storage += System.nanoTime() - start
                report(ImportStage.DONE, true)
                Result.success(published)
            } catch (e: Exception) {
                if (!canceled.get()) report(ImportStage.FAILED, true)
                Result.failure(when (e) {
                    is CancellationException, is M3uLoadException, is CatalogImportLimit, is StaleCatalogImport -> e
                    else -> CatalogStorageFailure()
                })
            } finally {
                active.getAndSet(null)?.cancel()
                // Also runs after coroutine cancellation. No suspend point can interrupt cleanup.
                ticket?.let { current ->
                    try { store.discard(current) } catch (_: Exception) {
                        // Invisible crash leftovers are removed by the next begin for this source.
                    }
                }
            }
            continuation.resumeWith(result)
        }
    }
}

/** Versioned JSON stays inside AES-GCM; no stream/guide URL or request header is a SQL column. */
internal object CatalogPayload {
    fun entry(entry: M3uChannel): ByteArray = JSONObject().apply {
        put("version", 1)
        put("name", entry.name); put("url", entry.url)
        put("group", entry.group ?: JSONObject.NULL); put("tvgId", entry.tvgId ?: JSONObject.NULL)
        put("tvgName", entry.tvgName ?: JSONObject.NULL); put("logo", entry.logo ?: JSONObject.NULL)
        put("number", entry.number ?: JSONObject.NULL)
        put("headers", JSONObject(entry.headers)); put("attributes", JSONObject(entry.attributes))
        put("catchup", JSONObject().apply {
            put("type", entry.catchup.type ?: JSONObject.NULL)
            put("source", entry.catchup.sourceTemplate ?: JSONObject.NULL)
            put("days", entry.catchup.days ?: JSONObject.NULL)
            put("correction", entry.catchup.correction ?: JSONObject.NULL)
        })
    }.toString().toByteArray(Charsets.UTF_8)

    fun header(header: M3uHeader): ByteArray = JSONObject().apply {
        put("version", 1); put("epgUrls", org.json.JSONArray(header.epgUrls))
        put("attributes", JSONObject(header.attributes))
    }.toString().toByteArray(Charsets.UTF_8)
}
