package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.Callable
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CatalogSource(val sourceId: String, val name: String, val generation: String, val entries: Int) {
    override fun toString() = "CatalogSource(redacted)"
}
internal class CatalogChanged : IllegalStateException("Catalog unavailable")
internal class CatalogUnreadable : IllegalStateException("Catalog unreadable")
internal class CatalogDecodedEntry(val title: String, val group: String?, val number: String?,
    val tvgId: String?, val url: String, val headers: Map<String, String>, val logo: String?) {
    override fun toString() = "CatalogDecodedEntry(redacted)"
}

internal class CatalogReader(
    private val db: LunaDatabase, cipher: ConnectionCipher,
    private val open: (String, ByteArray, ByteArray) -> ByteArray = cipher::openBytes,
    private val openConnection: (ConnectionRow) -> Connection = cipher::open
) {
    private val dao = db.catalog()
    val sources = dao.available().distinctUntilChanged()
    private fun <T> transaction(action: () -> T): T = db.runInTransaction(Callable { action() })

    private fun validate(id: String, generation: String): CatalogRunRow {
        val source = dao.source(id) ?: throw CatalogChanged()
        val run = dao.run(id) ?: throw CatalogChanged()
        if (!source.enabled || !source.loadLive || source.kind != "M3U" ||
            run.publishedGeneration != generation || run.entries !in 1..100_000) throw CatalogChanged()
        return run
    }
    private fun decode(row: CatalogEntryRow): CatalogDecodedEntry {
        val bytes = open("catalog.v1\u0000${row.sourceId}\u0000${row.generation}\u0000${row.ordinal}",
            row.nonce, row.ciphertext)
        try {
            require(bytes.size <= 256 * 1024)
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            require(json.getInt("version") == 1)
            fun optional(key: String) = if (json.isNull(key)) null else json.getString(key)
            val headers = json.getJSONObject("headers")
            val values = headers.keys().asSequence().associateWith { headers.getString(it) }
            val allowed = setOf("user-agent", "referer", "origin", "cookie", "authorization")
            require(values.size <= allowed.size && values.keys.map { it.lowercase(Locale.ROOT) }.distinct().size == values.size)
            require(values.all { (key, value) -> key.lowercase(Locale.ROOT) in allowed &&
                value.isNotEmpty() && value.length <= 16_384 && value.all { it.code in 32..126 } })
            val url = json.getString("url")
            require(PlaylistStreamPolicy.validUrl(url))
            return CatalogDecodedEntry(json.getString("name"), optional("group"), optional("number"),
                optional("tvgId"), url, values, optional("logo"))
        } finally { bytes.fill(0) }
    }

    /** Streaming scan builds only lightweight metadata; ciphertext/plain stream URLs are not retained. */
    suspend fun index(source: CatalogSource): PlaylistIndex = withContext(Dispatchers.IO) {
        try {
            val context = currentCoroutineContext()
            val seeds = ArrayList<PlaylistSeed>()
            var offset = 0
            val total = transaction { validate(source.sourceId, source.generation).entries }
            while (offset < total) {
                context.ensureActive()
                val rows = transaction {
                    validate(source.sourceId, source.generation)
                    dao.generationPage(source.sourceId, source.generation, offset, minOf(100, total - offset))
                }
                if (rows.size != minOf(100, total - offset)) throw CatalogUnreadable()
                rows.forEachIndexed { index, row ->
                    context.ensureActive()
                    if (row.generation != source.generation || row.ordinal != offset + index) throw CatalogChanged()
                    val entry = decode(row)
                    seeds.add(PlaylistSeed(row.ordinal, entry.title, entry.group, entry.number, entry.tvgId,
                        PlaylistIdentity.streamKey(entry.url, entry.headers)))
                }
                offset += rows.size
            }
            val index = PlaylistIndex.build(source.sourceId, source.generation, seeds) { context.ensureActive() }
            context.ensureActive()
            transaction { validate(source.sourceId, source.generation) }
            index
        } catch (e: CancellationException) { throw e }
          catch (e: CatalogChanged) { throw e }
          catch (_: Exception) { throw CatalogUnreadable() }
    }

    /** Read the logo on demand, never keep its URL in the channel index. */
    suspend fun logo(ref: PlaylistRef): String? = withContext(Dispatchers.IO) {
        try {
            val row = transaction {
                val run = validate(ref.sourceId, ref.generation)
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                dao.publishedEntry(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged()
            }
            currentCoroutineContext().ensureActive()
            val logo = ArtworkPolicy.url(decode(row).logo)
            transaction { validate(ref.sourceId, ref.generation) }
            logo
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { null }
    }

    /** Re-resolves an opaque reference on every player attempt, never an old URL captured by UI. */
    suspend fun resolve(ref: PlaylistRef): PlayableStream = withContext(Dispatchers.IO) {
        try {
            val (row, connection) = transaction {
                val run = validate(ref.sourceId, ref.generation)
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                (dao.publishedEntry(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged()) to
                    (dao.connection(ref.sourceId) ?: throw CatalogUnreadable())
            }
            currentCoroutineContext().ensureActive()
            val entry = decode(row)
            val headers = entry.headers.toMutableMap()
            if (headers.keys.none { it.equals("User-Agent", true) }) {
                val agent = openConnection(connection).userAgent
                if (agent.isNotBlank()) {
                    require(agent.all { it.code in 32..126 })
                    headers["User-Agent"] = agent
                }
            }
            currentCoroutineContext().ensureActive()
            transaction { validate(ref.sourceId, ref.generation) }
            PlayableStream(entry.url, headers)
        } catch (e: CancellationException) { throw e }
          catch (_: CatalogChanged) { throw ProviderException(ProviderFailure.UNSUPPORTED) }
          catch (_: Exception) { throw ProviderException(ProviderFailure.STORAGE) }
    }
}
