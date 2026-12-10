package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sources")
data class SourceRow(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val enabled: Boolean,
    val loadLive: Boolean,
    val loadMovies: Boolean,
    val loadSeries: Boolean,
) {
    fun model(): Source {
        val portal = kind == SourceKind.VPORTAL.name
        val vod = loadMovies || loadSeries
        return Source(id, name, SourceKind.valueOf(kind), enabled, loadLive && !portal,
            if (portal) vod else loadMovies, if (portal) vod else loadSeries)
    }
    companion object {
        fun from(source: Source) = with(source) {
            SourceRow(id, name, kind.name, enabled, loadLive, loadMovies, loadSeries)
        }
    }
}

@Entity(
    tableName = "connections",
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"], childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)],
)
class ConnectionRow(@PrimaryKey val sourceId: String, val endpoint: String,
    val userAgent: String = "", val epgUrl: String = "", val liveFormat: String = "AUTO",
    val epgShiftMinutes: Int = 0, val nonce: ByteArray? = null, val ciphertext: ByteArray? = null,
    val revision: String = java.util.UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "''") val mac: String = "",
    @ColumnInfo(defaultValue = "''") val portalKey: String = "",
    @ColumnInfo(defaultValue = "''") val serial: String = "",
    @ColumnInfo(defaultValue = "''") val deviceId: String = "",
    @ColumnInfo(defaultValue = "''") val deviceId2: String = "",
    @ColumnInfo(defaultValue = "''") val signature: String = "") {
    override fun toString() = "ConnectionRow(redacted)"
}

data class MovieSource(val id: String, val name: String, val revision: String,
                       val kind: String = SourceKind.XTREAM.name)

@Dao
interface SourceDao {
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.kind IN ('XTREAM', 'STALKER', 'VPORTAL') ORDER BY s.name COLLATE NOCASE, s.id""")
    fun summarySources(): Flow<List<MovieSource>>
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.id = :id AND s.enabled = 1 AND s.kind = 'VPORTAL'
        AND ((:movies = 1 OR :movies = 0) AND (s.loadMovies = 1 OR s.loadSeries = 1))""")
    suspend fun vportalSummarySource(id: String, movies: Boolean): MovieSource?
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.enabled = 1 AND (s.loadMovies = 1 OR (s.kind = 'VPORTAL' AND s.loadSeries = 1)) AND s.kind IN ('XTREAM', 'STALKER', 'VPORTAL')
        ORDER BY s.name COLLATE NOCASE, s.id""")
    fun movieSources(): Flow<List<MovieSource>>
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.enabled = 1 AND (s.loadMovies = 1 OR s.loadSeries = 1) AND s.kind = 'VPORTAL'
        ORDER BY s.name COLLATE NOCASE, s.id""")
    fun vportalSources(): Flow<List<MovieSource>>
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.id = :id AND s.enabled = 1 AND (s.loadMovies = 1 OR (s.kind = 'VPORTAL' AND s.loadSeries = 1)) AND s.kind IN ('XTREAM', 'STALKER', 'VPORTAL')""")
    suspend fun movieSource(id: String): MovieSource?
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.enabled = 1 AND (s.loadSeries = 1 OR (s.kind = 'VPORTAL' AND s.loadMovies = 1)) AND s.kind IN ('XTREAM', 'STALKER', 'VPORTAL')
        ORDER BY s.name COLLATE NOCASE, s.id""")
    fun seriesSources(): Flow<List<MovieSource>>
    @Query("""SELECT s.id, s.name, c.revision, s.kind FROM sources s JOIN connections c ON c.sourceId = s.id
        WHERE s.id = :id AND s.enabled = 1 AND (s.loadSeries = 1 OR (s.kind = 'VPORTAL' AND s.loadMovies = 1)) AND s.kind IN ('XTREAM', 'STALKER', 'VPORTAL')""")
    suspend fun seriesSource(id: String): MovieSource?
    @Query("SELECT * FROM sources ORDER BY name COLLATE NOCASE, id")
    fun observe(): Flow<List<SourceRow>>
    @Query("SELECT id FROM sources ORDER BY id")
    fun observeIds(): Flow<List<String>>
    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun get(id: String): SourceRow?
    @Query("SELECT * FROM connections WHERE sourceId = :id")
    suspend fun connection(id: String): ConnectionRow?
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(source: SourceRow)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConnection(connection: ConnectionRow)
    @Update
    suspend fun update(source: SourceRow): Int
    @Update
    suspend fun updateConnection(connection: ConnectionRow): Int
    @Query("UPDATE sources SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean): Int
    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: String): Int
}
@Database(entities = [SourceRow::class, ConnectionRow::class, CatalogRunRow::class, CatalogEntryRow::class, LibraryRow::class], version = 5, exportSchema = true)
abstract class LunaDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao
    abstract fun catalog(): CatalogDao
    abstract fun library(): LibraryDao
}
