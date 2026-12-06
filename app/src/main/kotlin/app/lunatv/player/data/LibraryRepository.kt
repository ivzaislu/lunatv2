package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Entity(tableName = "library_entries", primaryKeys = ["sourceId", "kind", "mediaKey"],
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"],
        childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)])
class LibraryRow(val sourceId: String, val kind: String, val mediaKey: String,
    val nonce: ByteArray, val ciphertext: ByteArray, val favoriteAt: Long?, val watchedAt: Long?) {
    override fun toString() = "LibraryRow(redacted)"
}
@Dao
interface LibraryDao {
    @Query("SELECT * FROM library_entries ORDER BY watchedAt DESC, favoriteAt DESC, sourceId, mediaKey")
    fun observe(): kotlinx.coroutines.flow.Flow<List<LibraryRow>>
    @Query("SELECT * FROM library_entries WHERE sourceId = :source AND kind = :kind AND mediaKey = :key")
    suspend fun get(source: String, kind: String, key: String): LibraryRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: LibraryRow)
    @Query("DELETE FROM library_entries WHERE favoriteAt IS NULL AND watchedAt IS NULL")
    suspend fun pruneEmpty()
    @Query("UPDATE library_entries SET favoriteAt = NULL WHERE rowid IN (SELECT rowid FROM library_entries WHERE favoriteAt IS NOT NULL ORDER BY favoriteAt DESC, rowid DESC LIMIT -1 OFFSET 500)")
    suspend fun trimFavorites()
    @Query("UPDATE library_entries SET watchedAt = NULL WHERE rowid IN (SELECT rowid FROM library_entries WHERE watchedAt IS NOT NULL ORDER BY watchedAt DESC, rowid DESC LIMIT -1 OFFSET 200)")
    suspend fun trimHistory()
    @Query("UPDATE library_entries SET favoriteAt = NULL WHERE sourceId = :source AND kind = :kind AND mediaKey = :key")
    suspend fun removeFavorite(source: String, kind: String, key: String)
    @Query("UPDATE library_entries SET watchedAt = NULL WHERE sourceId = :source AND kind = :kind AND mediaKey = :key")
    suspend fun removeHistory(source: String, kind: String, key: String)
    @Query("UPDATE library_entries SET watchedAt = NULL")
    suspend fun clearHistory()
}
internal data class LibraryEntry(val item: LibraryItem, val favoriteAt: Long?, val watchedAt: Long?, val progress: WatchProgress) {
    override fun toString() = "LibraryEntry(redacted)"
}
internal class LibraryRepository(private val db: LunaDatabase, cipher: ConnectionCipher,
    private val seal: (String, ByteArray) -> EncryptedPayload = cipher::sealBytes,
    private val open: (String, ByteArray, ByteArray) -> ByteArray = cipher::openBytes,
    private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.library()
    private fun aad(source: String, kind: String, key: String) = "library.v1\u0000$source\u0000$kind\u0000$key"
    private fun decode(row: LibraryRow): LibraryEntry {
        val bytes = open(aad(row.sourceId, row.kind, row.mediaKey), row.nonce, row.ciphertext)
        try {
            require(bytes.size <= 64 * 1024)
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val key = LibraryKey(row.sourceId, MediaKind.valueOf(row.kind), json.getString("id"))
            require(key.digest == row.mediaKey)
            val progress = if (row.watchedAt == null) WatchProgress() else WatchProgress(
                json.optLong("position").coerceAtLeast(0),
                json.optLong("duration").takeIf { it > 0 }, json.optBoolean("completed"))
            return LibraryEntry(LibraryItem(key, json.getString("title")), row.favoriteAt, row.watchedAt, progress)
        } finally { bytes.fill(0) }
    }
    private fun encode(item: LibraryItem, favoriteAt: Long?, watchedAt: Long?, progress: WatchProgress): LibraryRow {
        val key = item.key
        val bytes = JSONObject().apply {
            put("id", key.mediaId); put("title", item.title.take(512).filterNot { it.isISOControl() })
            put("position", progress.positionMs); put("duration", progress.durationMs ?: JSONObject.NULL)
            put("completed", progress.completed)
        }.toString().toByteArray(Charsets.UTF_8)
        try {
            val encrypted = seal(aad(key.sourceId, key.kind.name, key.digest), bytes)
            return LibraryRow(key.sourceId, key.kind.name, key.digest, encrypted.nonce, encrypted.ciphertext, favoriteAt, watchedAt)
        } finally { bytes.fill(0) }
    }
    val entries = dao.observe().map { rows -> rows.map(::decode) }.flowOn(Dispatchers.IO)
    private suspend fun allowed(key: LibraryKey): Boolean {
        val source = db.sources().get(key.sourceId) ?: return false
        if (!source.enabled) return false
        return when (key.kind) {
            MediaKind.LIVE -> source.loadLive
            MediaKind.MOVIE -> source.loadMovies
            MediaKind.SERIES, MediaKind.EPISODE -> source.loadSeries
        }
    }
    suspend fun toggle(item: LibraryItem) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val key = item.key
            val row = dao.get(key.sourceId, key.kind.name, key.digest)
            if (row?.favoriteAt != null) dao.removeFavorite(key.sourceId, key.kind.name, key.digest)
            else {
                if (!allowed(key)) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val old = row?.let(::decode)
                dao.put(encode(item, now(), old?.watchedAt, old?.progress ?: WatchProgress()))
                dao.trimFavorites()
            }
            dao.pruneEmpty()
        }
    }
    suspend fun record(item: LibraryItem, progress: WatchProgress, at: Long = now()) = withContext(Dispatchers.IO) {
        if (item.key.kind == MediaKind.SERIES) return@withContext
        db.withTransaction {
            val key = item.key
            if (!allowed(key)) return@withTransaction
            val old = dao.get(key.sourceId, key.kind.name, key.digest)
            if (old?.watchedAt != null && old.watchedAt > at) return@withTransaction
            dao.put(encode(item, old?.favoriteAt, at, progress))
            dao.trimHistory(); dao.pruneEmpty()
        }
    }
    suspend fun remove(key: LibraryKey, favorite: Boolean) = withContext(Dispatchers.IO) {
        db.withTransaction {
            if (favorite) dao.removeFavorite(key.sourceId, key.kind.name, key.digest)
            else dao.removeHistory(key.sourceId, key.kind.name, key.digest)
            dao.pruneEmpty()
        }
    }
    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        db.withTransaction { dao.clearHistory(); dao.pruneEmpty() }
    }
}
