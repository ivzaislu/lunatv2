package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

internal enum class ImportStage { CONNECTING, PROCESSING, PUBLISHING, DONE, FAILED }
internal data class ImportProgress(val sourceId: String, val operation: Long, val stage: ImportStage,
    val bytes: Long, val entries: Int, val elapsedMs: Long, val encryptionMs: Long, val storageMs: Long,
    val failedPage: Int? = null, val failure: ProviderFailure? = null)

/** Bounded plain SQL catalog batches. Crypto is reserved for source login/password. */
internal class M3uCatalogImporter(
    private val store: CatalogStore, cipher: ConnectionCipher, private val scope: CoroutineScope,
    private val openConnection: (ConnectionRow) -> Connection = cipher::open,
    private val stalkerSession: (suspend (String) -> StalkerApi)? = null
) {
    val summaries = store.summaries
    private val loader by lazy { M3uHttpLoader(M3uHttpLimits(totalTimeoutMs = 300_000)) }
    private val mutableProgress = MutableStateFlow<ImportProgress?>(null)
    val progress = mutableProgress.asStateFlow()
    private val sequence = java.util.concurrent.atomic.AtomicLong()
    fun clearCanceledProgress(id: String) {
        mutableProgress.update { old ->
            if (old?.sourceId == id && old.stage !in setOf(ImportStage.DONE, ImportStage.FAILED)) null else old
        }
    }

    suspend fun importXtream(sourceId: String): CatalogSummary = importPortal(sourceId, SourceKind.XTREAM)
    suspend fun importStalker(sourceId: String): CatalogSummary = importPortal(sourceId, SourceKind.STALKER)

    private suspend fun importPortal(sourceId: String, kind: SourceKind): CatalogSummary = withContext(Dispatchers.IO) {
        val operation = sequence.incrementAndGet()
        val started = System.nanoTime()
        var entries = 0
        var storage = 0L
        var attemptedPage = 1
        var firstGapPage: Int? = null
        var firstGapReason: ProviderFailure? = null
        var failure: ProviderFailure? = null
        fun report(stage: ImportStage) {
            val value = ImportProgress(sourceId, operation, stage, 0L, entries,
                (System.nanoTime() - started) / 1_000_000L, 0L, storage / 1_000_000L,
                (firstGapPage ?: attemptedPage).takeIf { failure != null }, failure)
            mutableProgress.update { old -> if (old == null || old.operation <= operation) value else old }
        }
        val context = currentCoroutineContext()
        report(ImportStage.CONNECTING)
        var ticket: CatalogTicket? = null
        try {
            val current = store.begin(sourceId, kind)
            ticket = current
            fun <T> append(channels: List<T>, payload: (Int, T) -> CatalogEntryRow) {
                if (channels.isEmpty()) throw ProviderException(ProviderFailure.INCOMPLETE)
                report(ImportStage.PROCESSING)
                var offset = 0
                while (offset < channels.size) {
                    context.ensureActive()
                    val end = minOf(offset + 250, channels.size)
                    val start = System.nanoTime()
                    store.append(current, channels.subList(offset, end).mapIndexed { i, channel ->
                        payload(current.nextOrdinal + i, channel)
                    })
                    storage += System.nanoTime() - start
                    entries = current.nextOrdinal
                    offset = end
                    report(ImportStage.PROCESSING)
                }
            }
            if (kind == SourceKind.STALKER) {
                val api = stalkerSession?.invoke(sourceId) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val categories = api.liveCategories().associateBy { it.id }
                try {
                    api.scanLiveChannels(retryPages = true, onAttempt = { attemptedPage = it },
                        continueAfterGap = true, onGap = { page, reason ->
                            if (firstGapPage == null) { firstGapPage = page; firstGapReason = reason }
                        }) { page ->
                        append(page) { ordinal, channel ->
                            CatalogPayload.stalkerLive(current, ordinal, channel, categories[channel.categoryId]?.name)
                        }
                    }
                } catch (e: ProviderException) {
                    if (entries == 0 || e.reason == ProviderFailure.STORAGE) throw e
                    context.ensureActive()
                    failure = firstGapReason ?: e.reason
                    report(ImportStage.PUBLISHING)
                    val result = store.publishPartialStalker(current, firstGapPage ?: attemptedPage,
                        requireNotNull(failure)) { context.ensureActive() }
                    entries = result.entries
                    report(ImportStage.DONE)
                    return@withContext result
                }
            } else {
                val api = XtreamApi(openConnection(current.connection))
                val extension = api.liveExtension(api.validateAccess())
                val categories = api.categories(MediaKind.LIVE).associateBy { it.id }
                append(api.liveChannels()) { ordinal, channel ->
                    CatalogPayload.xtreamLive(current, ordinal, channel, categories[channel.categoryId]?.name, extension)
                }
            }
            context.ensureActive()
            report(ImportStage.PUBLISHING)
            val result = store.publish(current, entries, 0, 0, checkCanceled = { context.ensureActive() })
            report(ImportStage.DONE)
            result
        } catch (e: CancellationException) { throw e }
          catch (e: Exception) {
            report(ImportStage.FAILED)
            throw when (e) {
                is ProviderException, is CatalogImportLimit, is StaleCatalogImport -> e
                else -> CatalogStorageFailure()
            }
        } finally {
            // Blocking cleanup on IO, even when cancellation is already set.
            ticket?.let { try { store.discard(it) } catch (_: Exception) {} }
        }
    }

    suspend fun import(sourceId: String): CatalogSummary = coroutineScope { suspendCancellableCoroutine { continuation ->
        val operation = sequence.incrementAndGet()
        val started = System.nanoTime()
        var bytes = 0L
        var entries = 0
        var storage = 0L
        var lastUpdate = 0L
        var lastLog = 0L
        fun snapshot(stage: ImportStage) = ImportProgress(sourceId, operation, stage, bytes, entries,
            (System.nanoTime() - started) / 1_000_000, 0L, storage / 1_000_000)
        mutableProgress.value = snapshot(ImportStage.CONNECTING)
        Diagnostics.event(DiagnosticEvent.IMPORT_START, DiagnosticField.OPERATION to operation)
        fun report(stage: ImportStage, force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && now - lastUpdate < 250_000_000L) return
            lastUpdate = now
            val value = snapshot(stage)
            mutableProgress.update { old -> if (old?.operation == operation) value else old }
            if (force || now - lastLog >= 1_000_000_000L) {
                lastLog = now
                Diagnostics.event(when (stage) {
                    ImportStage.CONNECTING -> DiagnosticEvent.IMPORT_START
                    ImportStage.PROCESSING -> DiagnosticEvent.IMPORT_PROGRESS
                    ImportStage.PUBLISHING -> DiagnosticEvent.IMPORT_PUBLISH
                    ImportStage.DONE -> DiagnosticEvent.IMPORT_DONE
                    ImportStage.FAILED -> DiagnosticEvent.IMPORT_FAILED
                }, DiagnosticField.OPERATION to operation, DiagnosticField.ENTRIES to entries.toLong(),
                    DiagnosticField.BYTES to bytes, DiagnosticField.ELAPSED_MS to value.elapsedMs,
                    DiagnosticField.CRYPTO_MS to value.encryptionMs, DiagnosticField.STORAGE_MS to value.storageMs)
            }
        }
        val canceled = AtomicBoolean()
        val active = AtomicReference<M3uHttpLoad?>()
        fun checkCanceled() { if (canceled.get()) throw CancellationException("Catalog import canceled") }
        continuation.invokeOnCancellation { canceled.set(true); active.get()?.cancel() }
        launch(Dispatchers.IO) {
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
                    val row = CatalogPayload.entry(current, ordinal, entry)
                    batch.add(row)
                    batchBytes += row.sizeBytes()
                    entries++
                    if (batch.size >= 500 || batchBytes >= 2L * 1024 * 1024) flush()
                    report(ImportStage.PROCESSING)
                }
                flush()
                checkCanceled()
                report(ImportStage.PUBLISHING, true)
                val header = CatalogPayload.header(parsed.header)
                if (header.toByteArray(Charsets.UTF_8).size > 256 * 1024) throw CatalogImportLimit()
                val start = System.nanoTime()
                val published = store.publish(current, parsed.entries, parsed.skipped, parsed.unsupported,
                    header, ::checkCanceled)
                storage += System.nanoTime() - start
                report(ImportStage.DONE, true)
                Result.success(published)
            } catch (e: Exception) {
                if (!canceled.get()) {
                    report(ImportStage.FAILED, true)
                    if (e is M3uLoadException) Diagnostics.event(DiagnosticEvent.IMPORT_FAILED,
                        DiagnosticField.OPERATION to operation, DiagnosticField.ERROR_CODE to e.reason.ordinal.toLong(),
                        DiagnosticField.HTTP_CODE to (e.httpCode ?: 0).toLong())
                } else Diagnostics.event(DiagnosticEvent.IMPORT_CANCELED, DiagnosticField.OPERATION to operation)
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
    } }
}

/** SQL fields for catalog metadata; JSON only for variable-length header/attribute maps. */
internal object CatalogPayload {
    fun entry(ticket: CatalogTicket, ordinal: Int, entry: M3uChannel): CatalogEntryRow {
        // Extra attributes can repeat authorization values; never store those as extra metadata.
        val attributes = entry.attributes.filterKeys {
            !it.contains("authorization", true) && !it.contains("cookie", true) &&
                !it.contains("password", true) && !it.contains("token", true)
        }
        return CatalogEntryRow(ticket.source.id, ticket.generation, ordinal,
            entry.name, entry.group, entry.number, entry.tvgId, PlaylistIdentity.streamKey(entry.url, entry.headers),
            entry.url, entry.logo, entry.tvgName, JSONObject(entry.headers).toString(), JSONObject(attributes).toString(),
            entry.catchup.type, entry.catchup.sourceTemplate, entry.catchup.days, entry.catchup.correction,
            null, null)
    }
    fun xtreamLive(ticket: CatalogTicket, ordinal: Int, channel: XtreamApi.LiveChannel,
                   category: String?, extension: String): CatalogEntryRow {
        require(ticket.source.kind == "XTREAM" && extension in setOf("ts", "m3u8"))
        val locator = "xtream:${channel.id}:$extension"
        val attributes = JSONObject().apply {
            channel.archiveDays?.let { put("tv_archive", 1); put("tv_archive_duration", it) }
        }
        // No credential-bearing playback URL stored. Archive capability is kept
        // as local capability metadata.
        return CatalogEntryRow(ticket.source.id, ticket.generation, ordinal,
            channel.title, category, channel.number, channel.epgId,
            PlaylistIdentity.digest("xtream.live.v1", channel.id), locator, channel.logo, channel.title,
            "{}", attributes.toString(), channel.archiveDays?.let { "xc" }, null, channel.archiveDays, null, null, null)
    }

    fun stalkerLive(ticket: CatalogTicket, ordinal: Int, channel: StalkerApi.LiveChannel,
                    category: String?): CatalogEntryRow {
        require(ticket.source.kind == "STALKER")
        return CatalogEntryRow(ticket.source.id, ticket.generation, ordinal,
            channel.title, category, channel.number, channel.epgId,
            PlaylistIdentity.digest("stalker.live.v1", channel.id), "stalker:" + channel.command,
            channel.logo, channel.title, "{}", JSONObject().put("stalker_channel_id", channel.id).toString(),
            channel.archiveEnabled?.let { if (it) "stalker" else "none" }, null, null, null, null, null)
    }

    fun header(header: M3uHeader): String = JSONObject().apply {
        put("version", 1); put("epgUrls", org.json.JSONArray(header.epgUrls))
        put("attributes", JSONObject(header.attributes))
    }.toString()
}
