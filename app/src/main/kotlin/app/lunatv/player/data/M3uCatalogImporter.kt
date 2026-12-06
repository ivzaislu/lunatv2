package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

/** The callback writes bounded, encrypted batches; only EOF permits publication. */
internal class M3uCatalogImporter(
    private val store: CatalogStore, cipher: ConnectionCipher, private val scope: CoroutineScope,
    private val openConnection: (ConnectionRow) -> Connection = cipher::open,
    private val seal: (String, ByteArray) -> EncryptedPayload = cipher::sealBytes
) {
    val summaries = store.summaries
    private val loader by lazy { M3uHttpLoader() }

    suspend fun import(sourceId: String): CatalogSummary = suspendCancellableCoroutine { continuation ->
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
                val batch = ArrayList<CatalogEntryRow>(100)
                fun flush() {
                    if (batch.isEmpty()) return
                    checkCanceled()
                    store.append(current, batch.toList())
                    batch.clear()
                }
                val parsed = load.execute { entry ->
                    checkCanceled()
                    val ordinal = current.nextOrdinal + batch.size
                    val clear = CatalogPayload.entry(entry)
                    val encrypted = try { seal(current.aad(ordinal), clear) }
                        finally { clear.fill(0) }
                    batch.add(CatalogEntryRow(sourceId, current.generation, ordinal, encrypted.nonce, encrypted.ciphertext))
                    if (batch.size == 100) flush()
                }
                flush()
                checkCanceled()
                val header = CatalogPayload.header(parsed.header)
                val encryptedHeader = try { cipher.sealBytes(current.headerAad(), header) }
                    finally { header.fill(0) }
                if (encryptedHeader.ciphertext.size > 256 * 1024) throw CatalogImportLimit()
                Result.success(store.publish(current, parsed.entries, parsed.skipped, parsed.unsupported,
                    encryptedHeader, ::checkCanceled))
            } catch (e: Exception) {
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
