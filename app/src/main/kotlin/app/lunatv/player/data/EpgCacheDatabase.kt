package app.lunatv.player.data

import androidx.room.*
import java.util.UUID
import java.util.concurrent.Callable
import kotlinx.coroutines.sync.Mutex

/** Disposable, source-scoped EPG cache. Kept separate from user-owned luna.db;
 * no migrations or destructive resets of sources, catalog, favourites or history.
 */
@Entity(tableName = "epg_snapshots")
internal class EpgSnapshot(
    @PrimaryKey val sourceId: String,
    val fingerprint: String, val generation: String,
    val startMs: Long, val endMs: Long, val loadedMs: Long
) {
    fun covers(key: String, from: Long, to: Long) =
        fingerprint == key && startMs <= from && endMs >= to
    fun fresh(now: Long, ttlMs: Long = 6L * 60 * 60 * 1000) = now >= loadedMs && now - loadedMs < ttlMs
}

@Entity(tableName = "epg_programmes",
    primaryKeys = ["sourceId", "generation", "channelId", "startMs", "programmeId"])
internal class EpgProgrammeRow(
    val sourceId: String, val generation: String, val channelId: String,
    val startMs: Long, val programmeId: String, val endMs: Long,
    val title: String, val description: String?
)

@Dao
internal interface EpgCacheDao {
    @Query("SELECT * FROM epg_snapshots WHERE sourceId = :source")
    fun snapshot(source: String): EpgSnapshot?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putSnapshot(snapshot: EpgSnapshot)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun append(rows: List<EpgProgrammeRow>)
    @Query("""SELECT * FROM epg_programmes WHERE sourceId = :source AND generation = :generation
        AND channelId = :channel AND startMs < :to AND endMs > :from
        ORDER BY startMs, endMs, programmeId LIMIT 512""")
    fun programmes(source: String, generation: String, channel: String, from: Long, to: Long): List<EpgProgrammeRow>
    @Query("DELETE FROM epg_programmes WHERE sourceId = :source AND generation != :keep")
    fun deleteOthers(source: String, keep: String)
    @Query("DELETE FROM epg_programmes WHERE sourceId = :source AND generation = :generation")
    fun deleteGeneration(source: String, generation: String)
    @Query("DELETE FROM epg_programmes WHERE sourceId = :source")
    fun deleteProgrammes(source: String)
    @Query("DELETE FROM epg_snapshots WHERE sourceId = :source")
    fun deleteSnapshot(source: String)
    @Query("SELECT sourceId FROM epg_snapshots UNION SELECT DISTINCT sourceId FROM epg_programmes")
    fun sourceIds(): List<String>
}

/** Schema is deliberately not exported: this separate database is a reproducible cache. */
@Database(entities = [EpgSnapshot::class, EpgProgrammeRow::class], version = 1, exportSchema = false)
internal abstract class EpgCacheDatabase : RoomDatabase() {
    abstract fun epg(): EpgCacheDao
}

internal class EpgCacheStore(private val db: EpgCacheDatabase) {
    val mutex = Mutex() // shared across guide instances, protects staging and publication
    private val failures = mutableMapOf<String, Pair<String, Long>>()
    // Access only while holding mutex. Monotonic time avoids wall-clock jumps.
    fun backoff(source: String, fingerprint: String): Boolean {
        val failed = failures[source] ?: return false
        return failed.first == fingerprint && System.nanoTime() - failed.second < 15L * 60 * 1_000_000_000
    }
    fun failed(source: String, fingerprint: String) {
        failures[source] = fingerprint to System.nanoTime()
    }
    fun succeeded(source: String) { failures.remove(source) }
    private val dao = db.epg()
    private fun <T> transaction(action: () -> T): T = db.runInTransaction(Callable { action() })
    fun snapshot(source: String) = dao.snapshot(source)
    fun begin(source: String): String = transaction {
        val old = dao.snapshot(source)
        if (old == null) dao.deleteProgrammes(source) else dao.deleteOthers(source, old.generation)
        UUID.randomUUID().toString()
    }
    fun append(rows: List<EpgProgrammeRow>) = dao.append(rows)
    fun publish(snapshot: EpgSnapshot, checkActive: () -> Unit) = transaction {
        checkActive()
        dao.putSnapshot(snapshot)
        dao.deleteOthers(snapshot.sourceId, snapshot.generation)
        checkActive()
    }
    fun discard(source: String, generation: String) = transaction {
        if (dao.snapshot(source)?.generation != generation) dao.deleteGeneration(source, generation)
    }
    fun programmes(snapshot: EpgSnapshot, channel: String, from: Long, to: Long) =
        dao.programmes(snapshot.sourceId, snapshot.generation, channel, from, to)
    /** Read a compatible published snapshot atomically, even while another generation imports. */
    fun readPublished(source: String, fingerprint: String, channel: String, from: Long, to: Long): List<EpgProgrammeRow> =
        transaction {
            val snapshot = dao.snapshot(source)?.takeIf { it.covers(fingerprint, from, to) }
                ?: return@transaction emptyList()
            dao.programmes(source, snapshot.generation, channel, from, to)
        }

    fun clear(source: String? = null) = transaction {
        val ids = if (source == null) dao.sourceIds() else listOf(source)
        if (source == null) failures.clear() else failures.remove(source)
        ids.forEach {
            dao.deleteProgrammes(it)
            dao.deleteSnapshot(it)
        }
    }

    fun prune(keep: Set<String>) = transaction {
        failures.keys.retainAll(keep)
        dao.sourceIds().filterNot { it in keep }.forEach {
            dao.deleteProgrammes(it)
            dao.deleteSnapshot(it)
        }
    }
}
