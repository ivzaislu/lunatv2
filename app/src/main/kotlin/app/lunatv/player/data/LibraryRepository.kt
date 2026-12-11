package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Entity(tableName = "library_entries", primaryKeys = ["sourceId", "kind", "mediaKey"],
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"],
        childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)])
class LibraryRow(val sourceId: String, val kind: String, val mediaKey: String,
    val mediaId: String, val title: String, val positionMs: Long, val durationMs: Long?, val completed: Boolean,
    val favoriteAt: Long?, val watchedAt: Long?) {
    override fun toString() = "LibraryRow(redacted)"
}
data class LiveFavoriteIdentity(val sourceId: String, val mediaId: String, val mediaKey: String) {
    override fun toString() = "LiveFavoriteIdentity(redacted)"
}
@Dao
interface LibraryDao {
    @Query("SELECT sourceId, mediaId, mediaKey FROM library_entries WHERE kind = 'LIVE' AND favoriteAt IS NOT NULL")
    fun observeLiveFavoriteIdentities(): kotlinx.coroutines.flow.Flow<List<LiveFavoriteIdentity>>
    @Query("SELECT EXISTS(SELECT 1 FROM library_entries WHERE sourceId = :source AND kind = :kind AND mediaKey = :key AND mediaId = :mediaId AND favoriteAt IS NOT NULL)")
    fun observeFavorite(source: String, kind: String, key: String, mediaId: String): kotlinx.coroutines.flow.Flow<Boolean>
    @Query("SELECT EXISTS(SELECT 1 FROM library_entries WHERE sourceId = :source AND kind = 'ARCHIVE' AND mediaKey = :key AND favoriteAt IS NOT NULL)")
    fun observeArchiveFavorite(source: String, key: String): kotlinx.coroutines.flow.Flow<Boolean>
    @Query("SELECT * FROM library_entries ORDER BY watchedAt DESC, favoriteAt DESC, sourceId, mediaKey")
    fun observe(): kotlinx.coroutines.flow.Flow<List<LibraryRow>>
    @Query("SELECT * FROM library_entries WHERE kind = 'LIVE' AND watchedAt IS NOT NULL ORDER BY watchedAt DESC, rowid DESC LIMIT 1")
    suspend fun lastLive(): LibraryRow?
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
internal data class ArchiveHistoryEntry(val item: ArchiveHistoryItem, val watchedAt: Long, val progress: WatchProgress)
internal data class ArchiveFavoriteEntry(val item: ArchiveHistoryItem, val favoriteAt: Long, val progress: WatchProgress)
internal data class LibrarySnapshot(val entries: List<LibraryEntry>, val archives: List<ArchiveHistoryEntry>,
                                    val archiveFavorites: List<ArchiveFavoriteEntry> = emptyList())

internal class LibraryRepository(private val db: LunaDatabase,
    private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.library()
    private fun decode(row: LibraryRow): LibraryEntry {
        val key = LibraryKey(row.sourceId, MediaKind.valueOf(row.kind), row.mediaId)
        require(key.digest == row.mediaKey)
        val progress = if (row.watchedAt == null) WatchProgress()
            else WatchProgress(row.positionMs, row.durationMs, row.completed)
        return LibraryEntry(decodeLibraryTitle(key, row.title), row.favoriteAt, row.watchedAt, progress)
    }
    private fun encode(item: LibraryItem, favoriteAt: Long?, watchedAt: Long?, progress: WatchProgress): LibraryRow {
        val key = item.key
        return LibraryRow(key.sourceId, key.kind.name, key.digest, key.mediaId,
            encodeLibraryTitle(item), progress.positionMs, progress.durationMs,
            progress.completed, favoriteAt, watchedAt)
    }
    private val archiveKind = "ARCHIVE"
    private fun decodeArchiveItem(row: LibraryRow): ArchiveHistoryItem? = runCatching {
        val data = JSONObject(row.mediaId)
        val key = ArchiveHistoryKey(GuideChannelKey(row.sourceId, data.getString("channel")),
            data.getString("programme"), data.getLong("start"), data.getLong("end"))
        require(key.digest == row.mediaKey)
        ArchiveHistoryItem(key, row.title, data.getString("channelTitle"),
            data.optString("description", "").takeIf { it.isNotBlank() }?.take(4096))
    }.getOrNull()
    private fun archiveProgress(row: LibraryRow) = if (row.watchedAt == null) WatchProgress()
        else WatchProgress(row.positionMs, row.durationMs, row.completed)
    private fun decodeArchive(row: LibraryRow): ArchiveHistoryEntry? {
        val watched = row.watchedAt ?: return null
        val item = decodeArchiveItem(row) ?: return null
        return runCatching { ArchiveHistoryEntry(item, watched, archiveProgress(row)) }.getOrNull()
    }
    private fun decodeArchiveFavorite(row: LibraryRow): ArchiveFavoriteEntry? {
        val favorite = row.favoriteAt ?: return null
        val item = decodeArchiveItem(row) ?: return null
        return runCatching { ArchiveFavoriteEntry(item, favorite, archiveProgress(row)) }.getOrNull()
    }
    val snapshots = dao.observe().map { rows ->
        val archives = rows.filter { it.kind == archiveKind }
        LibrarySnapshot(rows.filter { it.kind != archiveKind }.map(::decode),
            archives.mapNotNull(::decodeArchive), archives.mapNotNull(::decodeArchiveFavorite))
    }.flowOn(Dispatchers.IO)
    val entries = snapshots.map { it.entries }
    // TV consumers do not need titles, playback progress or archive JSON.
    val liveFavoriteKeys = dao.observeLiveFavoriteIdentities().map { rows ->
        rows.mapNotNull { row ->
            runCatching { LibraryKey(row.sourceId, MediaKind.LIVE, row.mediaId) }
                .getOrNull()?.takeIf { it.digest == row.mediaKey }
        }.toSet()
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
    fun favorite(key: LibraryKey) = dao.observeFavorite(key.sourceId, key.kind.name, key.digest, key.mediaId)
        .distinctUntilChanged()
    suspend fun lastLive(): LibraryKey? = withContext(Dispatchers.IO) { dao.lastLive()?.let(::decode)?.item?.key }

    /** One indexed row for playback resume, rather than decoding all history and favorites. */
    suspend fun progress(key: LibraryKey): WatchProgress? = withContext(Dispatchers.IO) {
        dao.get(key.sourceId, key.kind.name, key.digest)?.takeIf { it.watchedAt != null }
            ?.let(::decode)?.takeIf { it.item.key == key }?.progress
    }

    fun archiveFavorite(key: ArchiveHistoryKey) = dao.observeArchiveFavorite(key.channel.sourceId, key.digest)
        .distinctUntilChanged()

    private fun archiveRow(item: ArchiveHistoryItem, favoriteAt: Long?, watchedAt: Long?,
                           progress: WatchProgress): LibraryRow {
        val key = item.key
        val metadata = JSONObject().put("channel", key.channel.mediaId).put("programme", key.programmeId)
            .put("start", key.startMs).put("end", key.endMs)
            .put("channelTitle", item.channelTitle.take(512).filterNot { it.isISOControl() })
        item.description?.take(4096)?.filterNot { it.isISOControl() && it != '\n' }
            ?.takeIf { it.isNotBlank() }?.let { metadata.put("description", it) }
        return LibraryRow(key.channel.sourceId, archiveKind, key.digest, metadata.toString(),
            item.title.take(512).filterNot { it.isISOControl() }, progress.positionMs, progress.durationMs,
            progress.completed, favoriteAt, watchedAt)
    }

    suspend fun recordArchive(item: ArchiveHistoryItem, progress: WatchProgress, at: Long = now()) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val key = item.key
                val source = db.sources().get(key.channel.sourceId)
                if (source == null || !source.enabled || !source.loadLive) return@withTransaction
                val old = dao.get(key.channel.sourceId, archiveKind, key.digest)
                if (old?.watchedAt != null && old.watchedAt > at) return@withTransaction
                // An unknown position must not erase a verified checkpoint from a previous viewing.
                val previous = old?.let(::decodeArchive)?.progress
                val safe = if (progress.durationMs == key.durationMs)
                    WatchProgress(progress.positionMs.coerceIn(0L, key.durationMs), key.durationMs, progress.completed)
                    else previous ?: WatchProgress()
                val description = item.description?.takeIf { it.isNotBlank() }
                    ?: old?.let(::decodeArchiveItem)?.description
                dao.put(archiveRow(item.copy(description = description), old?.favoriteAt, at, safe))
                dao.trimHistory(); dao.pruneEmpty()
            }
        }

    /** Existing history or an explicitly selected EPG programme. No playback
     * request is persisted, and bookmarking alone does not create history. */
    suspend fun toggleArchiveFavorite(key: ArchiveHistoryKey) = toggleArchiveFavorite(key, null)
    suspend fun toggleArchiveFavorite(item: ArchiveHistoryItem) = toggleArchiveFavorite(item.key, item)

    private suspend fun toggleArchiveFavorite(key: ArchiveHistoryKey, selected: ArchiveHistoryItem?) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val row = dao.get(key.channel.sourceId, archiveKind, key.digest)
                val old = row?.let(::decodeArchiveItem)
                require(row == null || old?.key == key)
                if (row?.favoriteAt != null) dao.removeFavorite(key.channel.sourceId, archiveKind, key.digest)
                else {
                    val source = db.sources().get(key.channel.sourceId)
                    if (source == null || !source.enabled || !source.loadLive)
                        throw ProviderException(ProviderFailure.UNSUPPORTED)
                    val item = selected ?: old ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                    require(item.key == key)
                    val description = item.description?.takeIf { it.isNotBlank() } ?: old?.description
                    dao.put(archiveRow(item.copy(description = description), now(), row?.watchedAt,
                        row?.let(::archiveProgress) ?: WatchProgress()))
                    dao.trimFavorites()
                }
                dao.pruneEmpty()
            }
        }

    suspend fun removeArchive(key: ArchiveHistoryKey, favorite: Boolean = false) = withContext(Dispatchers.IO) {
        db.withTransaction {
            if (favorite) dao.removeFavorite(key.channel.sourceId, archiveKind, key.digest)
            else dao.removeHistory(key.channel.sourceId, archiveKind, key.digest)
            dao.pruneEmpty()
        }
    }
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
                dao.put(encode(item.withLookupFrom(old?.item), now(), old?.watchedAt, old?.progress ?: WatchProgress()))
                dao.trimFavorites()
            }
            dao.pruneEmpty()
        }
    }
    /** Explicit single-item enrichment of an existing favorite only.
     * Never resurrect a removed bookmark or change its timestamps/progress. */
    suspend fun updateFavoriteMetadata(item: LibraryItem) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val key = item.key
            val row = dao.get(key.sourceId, key.kind.name, key.digest) ?: return@withTransaction
            if (row.favoriteAt == null || !allowed(key)) return@withTransaction
            val old = decode(row)
            val merged = item.withLookupFrom(old.item).copy(
                metadata = LibraryMetadataPolicy.merge(item.metadata, old.item.metadata),
                posterCacheKey = item.posterCacheKey ?: old.item.posterCacheKey,
                backdropCacheKey = item.backdropCacheKey ?: old.item.backdropCacheKey)
            dao.put(encode(merged, old.favoriteAt, old.watchedAt, old.progress))
        }
    }

    suspend fun record(item: LibraryItem, progress: WatchProgress, at: Long = now()) = withContext(Dispatchers.IO) {
        if (item.key.kind == MediaKind.SERIES) return@withContext
        db.withTransaction {
            val key = item.key
            if (!allowed(key)) return@withTransaction
            val old = dao.get(key.sourceId, key.kind.name, key.digest)
            if (old?.watchedAt != null && old.watchedAt > at) return@withTransaction
            val previous = old?.takeIf { it.watchedAt != null }?.let(::decode)?.progress
            val safe = if (key.kind in setOf(MediaKind.MOVIE, MediaKind.EPISODE) &&
                progress.durationMs == null && previous?.durationMs != null)
                previous.copy(completed = previous.completed || progress.completed)
            else progress
            dao.put(encode(item.withLookupFrom(old?.let(::decode)?.item), old?.favoriteAt, at, safe))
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
