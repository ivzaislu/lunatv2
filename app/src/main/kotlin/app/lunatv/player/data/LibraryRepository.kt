package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

@Entity(tableName = "library_entries", primaryKeys = ["sourceId", "kind", "mediaKey"],
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"],
        childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)])
class LibraryRow(val sourceId: String, val kind: String, val mediaKey: String,
    val mediaId: String, val title: String, val positionMs: Long, val durationMs: Long?, val completed: Boolean,
    val favoriteAt: Long?, val watchedAt: Long?) {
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
internal class LibraryRepository(private val db: LunaDatabase,
    private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.library()
    private fun decode(row: LibraryRow): LibraryEntry {
        val key = LibraryKey(row.sourceId, MediaKind.valueOf(row.kind), row.mediaId)
        require(key.digest == row.mediaKey)
        val progress = if (row.watchedAt == null) WatchProgress()
            else WatchProgress(row.positionMs, row.durationMs, row.completed)
        return LibraryEntry(LibraryItem(key, row.title), row.favoriteAt, row.watchedAt, progress)
    }
    private fun encode(item: LibraryItem, favoriteAt: Long?, watchedAt: Long?, progress: WatchProgress): LibraryRow {
        val key = item.key
        return LibraryRow(key.sourceId, key.kind.name, key.digest, key.mediaId,
            item.title.take(512).filterNot { it.isISOControl() }, progress.positionMs, progress.durationMs,
            progress.completed, favoriteAt, watchedAt)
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
