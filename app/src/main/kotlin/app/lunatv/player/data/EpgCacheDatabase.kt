package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.GuideChannelNames
import java.util.UUID
import java.util.concurrent.Callable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

@Entity(tableName = "epg_channel_names",
    primaryKeys = ["sourceId", "generation", "channelId", "normalized"],
    indices = [Index(value = ["sourceId", "generation", "normalized"])])
internal class EpgChannelNameRow(val sourceId: String, val generation: String,
    val channelId: String, val normalized: String, val label: String, val iconUrl: String? = null, val feedPriority: Int? = null)

internal class EpgChannelChoice(val channelId: String, val label: String) {
    override fun toString() = "EpgChannelChoice(redacted)"
}

internal class EpgChannelSearchRow(val channelId: String, val name: String?, val fallback: String)

/** Staging and retired generations are tracked durably. A published generation
 * has no marker. The importer holds the shared mutex from begin to discard.
 */
@Entity(tableName = "epg_retired", primaryKeys = ["sourceId", "generation"])
internal class EpgRetired(val sourceId: String, val generation: String)

@Dao
internal interface EpgCacheDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun retire(row: EpgRetired)
    @Query("DELETE FROM epg_retired WHERE sourceId = :source AND generation = :generation")
    fun unretire(source: String, generation: String)
    @Query("SELECT * FROM epg_retired ORDER BY sourceId,generation LIMIT 1")
    fun nextRetired(): EpgRetired?
    @Query("SELECT sourceId FROM epg_snapshots")
    fun publishedSources(): List<String>
    @Query("DELETE FROM epg_programmes WHERE rowid IN (SELECT rowid FROM epg_programmes WHERE sourceId = :source AND generation = :generation LIMIT :limit)")
    fun deleteProgrammeBatch(source: String, generation: String, limit: Int): Int
    @Query("DELETE FROM epg_channel_names WHERE rowid IN (SELECT rowid FROM epg_channel_names WHERE sourceId = :source AND generation = :generation LIMIT :limit)")
    fun deleteNameBatch(source: String, generation: String, limit: Int): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun appendNames(rows: List<EpgChannelNameRow>)
    @Query("SELECT iconUrl FROM epg_channel_names WHERE sourceId = :source AND generation = :generation AND channelId = :id AND normalized = ''")
    fun icon(source: String, generation: String, id: String): String?
    @Query("DELETE FROM epg_channel_names WHERE sourceId = :source AND generation != :keep")
    fun deleteOtherNames(source: String, keep: String)
    @Query("DELETE FROM epg_channel_names WHERE sourceId = :source AND generation = :generation")
    fun deleteGenerationNames(source: String, generation: String)
    @Query("DELETE FROM epg_channel_names WHERE sourceId = :source")
    fun deleteNames(source: String)
    @Query("""SELECT EXISTS(SELECT 1 FROM epg_programmes WHERE sourceId = :source
        AND generation = :generation AND channelId = :id)""")
    fun hasChannel(source: String, generation: String, id: String): Boolean
    @Query("SELECT DISTINCT channelId FROM epg_channel_names WHERE sourceId = :source AND generation = :generation AND normalized = '' AND channelId = :id COLLATE NOCASE AND COALESCE(feedPriority,0) = (SELECT MIN(COALESCE(feedPriority,0)) FROM epg_channel_names WHERE sourceId = :source AND generation = :generation AND normalized = '' AND channelId = :id COLLATE NOCASE) LIMIT 2")
    fun foldedIds(source: String, generation: String, id: String): List<String>
    @Query("SELECT COUNT(*) FROM epg_channel_names WHERE sourceId = :source AND generation = :generation")
    fun aliasCount(source: String, generation: String): Int
    @Query("SELECT COALESCE(SUM(length(channelId)+length(normalized)+length(label)),0) FROM epg_channel_names WHERE sourceId = :source AND generation = :generation")
    fun aliasChars(source: String, generation: String): Long
    @Query("SELECT sourceId,generation,channelId,normalized,label,NULL AS iconUrl,feedPriority FROM epg_channel_names WHERE sourceId = :source AND generation = :generation")
    fun aliases(source: String, generation: String): List<EpgChannelNameRow>
    @Query("SELECT EXISTS(SELECT 1 FROM epg_programmes WHERE sourceId = :source AND generation = :generation AND channelId = :id AND startMs < :to AND endMs > :from)")
    fun hasProgramme(source: String, generation: String, id: String, from: Long, to: Long): Boolean
    @Query("SELECT MIN(startMs) AS firstMs, MAX(endMs) AS lastMs FROM epg_programmes WHERE sourceId = :source AND generation = :generation")
    fun coverage(source: String, generation: String): EpgCoverage
    @Query("""SELECT DISTINCT channelId FROM epg_channel_names WHERE sourceId = :source AND generation = :generation
        AND normalized IN (:names) AND COALESCE(feedPriority,0) = (
            SELECT MIN(COALESCE(feedPriority,0)) FROM epg_channel_names
            WHERE sourceId = :source AND generation = :generation AND normalized IN (:names)) LIMIT 2""")
    fun matchNames(source: String, generation: String, names: List<String>): List<String>
    @Query("""SELECT channelId, MIN(CASE WHEN normalized = '' THEN NULL ELSE label END) AS name,
        MIN(label) AS fallback FROM epg_channel_names WHERE sourceId = :source AND generation = :generation
        AND (:query = '' OR instr(normalized, :query) > 0 OR instr(lower(channelId), :raw) > 0)
        GROUP BY channelId ORDER BY COALESCE(name, fallback) COLLATE NOCASE, channelId LIMIT 100""")
    fun searchNames(source: String, generation: String, query: String, raw: String): List<EpgChannelSearchRow>
    @Query("SELECT COUNT(*) FROM epg_programmes WHERE sourceId = :source AND generation = :generation")
    fun countProgrammes(source: String, generation: String): Long
    @Query("SELECT COUNT(DISTINCT channelId) FROM epg_programmes WHERE sourceId = :source AND generation = :generation")
    fun countChannels(source: String, generation: String): Int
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
    @Query("SELECT sourceId FROM epg_snapshots UNION SELECT DISTINCT sourceId FROM epg_programmes UNION SELECT DISTINCT sourceId FROM epg_channel_names")
    fun sourceIds(): List<String>
}

/** Schema is deliberately not exported: this separate database is a reproducible cache. */
@Database(entities = [EpgSnapshot::class, EpgProgrammeRow::class, EpgChannelNameRow::class, EpgRetired::class], version = 5, exportSchema = false)
internal abstract class EpgCacheDatabase : RoomDatabase() {
    abstract fun epg(): EpgCacheDao
    companion object {
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS epg_retired (sourceId TEXT NOT NULL, generation TEXT NOT NULL, PRIMARY KEY(sourceId,generation))")
                // Recover a pre-upgrade staging generation left by a killed process.
                // Only enumerate generations; never delete large tables during migration.
                for (table in listOf("epg_programmes", "epg_channel_names")) {
                    db.execSQL("INSERT OR IGNORE INTO epg_retired(sourceId,generation) SELECT DISTINCT r.sourceId,r.generation FROM " +
                        table + " r LEFT JOIN epg_snapshots s ON s.sourceId=r.sourceId AND s.generation=r.generation WHERE s.sourceId IS NULL")
                }
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE epg_channel_names ADD COLUMN feedPriority INTEGER")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE epg_channel_names ADD COLUMN iconUrl TEXT")
            }
        }
    }
}

internal class EpgCacheStore(private val db: EpgCacheDatabase, private val spoolDirectory: java.io.File? = null,
                             importScope: kotlinx.coroutines.CoroutineScope? = null) {
    private val imports = importScope?.let { EpgImportCoordinator<EpgImportOutcome>(it) }
    suspend fun sharedImport(key: String, action: suspend () -> EpgImportOutcome): EpgImportOutcome =
        imports?.run(key, action) ?: action()
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()
    private val mutableProgress = MutableStateFlow<EpgImportProgress?>(null)
    val progress = mutableProgress.asStateFlow()
    fun report(progress: EpgImportProgress) { mutableProgress.value = progress }
    fun finish(operation: Long, stage: EpgImportStage, error: Int = 0, http: Int = 0) {
        mutableProgress.update { old -> if (old?.operation == operation) old.copy(stage = stage, errorCode = error, httpCode = if (http != 0) http else old.httpCode) else old }
    }
    private fun changed() { mutableRevision.update { it + 1 } }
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
    private var spoolPrepared = false
    // Called only under import mutex. Remove leftovers after an interrupted process.
    fun prepareSpool(): java.io.File? {
        val directory = spoolDirectory ?: return null
        if (!spoolPrepared) {
            if (!directory.exists() && !directory.mkdirs() || !directory.isDirectory)
                throw app.lunatv.core.XmltvLoadException(app.lunatv.core.XmltvFailure.STORAGE)
            directory.listFiles()?.filter { it.isFile && it.name.startsWith("luna-xmltv-") && it.name.endsWith(".tmp") }
                ?.forEach { it.delete() }
            spoolPrepared = true
        }
        return directory
    }
    fun snapshot(source: String) = dao.snapshot(source)
    fun counts(source: String, fingerprint: String): Pair<Long, Int>? = transaction {
        val snapshot = dao.snapshot(source)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction null
        dao.countProgrammes(source, snapshot.generation) to dao.countChannels(source, snapshot.generation)
    }
    private val cleanupSignal = Channel<Unit>(Channel.CONFLATED)
    private fun requestCleanup() { cleanupSignal.trySend(Unit) }
    init {
        importScope?.launch {
            requestCleanup() // resume work after a previous process was killed
            for (signal in cleanupSignal) {
                try {
                    var removed = 0L
                    val started = System.nanoTime()
                    while (true) {
                        val batch = mutex.withLock { cleanupRetiredBatch() } ?: break
                        removed += batch
                        delay(25) // release the writer and give readers/imports a turn
                    }
                    if (removed > 0) EpgDiagnostics.event(DiagnosticEvent.EPG_CLEANUP_DONE,
                        DiagnosticField.ENTRIES to removed,
                        DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    EpgDiagnostics.event(DiagnosticEvent.EPG_CLEANUP_FAILED)
                    delay(30_000)
                    requestCleanup()
                }
            }
        }
    }

    /** Caller holds import mutex. Never deletes the published generation; a staging
     * marker is eligible only after its owning importer releases the mutex. */
    internal fun cleanupRetiredBatch(limit: Int = 1000): Int? = transaction {
        require(limit in 1..4000)
        val retired = dao.nextRetired() ?: return@transaction null
        val source = retired.sourceId
        val generation = retired.generation
        if (dao.snapshot(source)?.generation == generation) {
            dao.unretire(source, generation)
            return@transaction 0
        }
        val rows = dao.deleteProgrammeBatch(source, generation, limit)
        if (rows > 0) return@transaction rows
        val names = dao.deleteNameBatch(source, generation, limit)
        if (names == 0) dao.unretire(source, generation)
        names
    }

    fun begin(source: String): String = transaction {
        UUID.randomUUID().toString().also { dao.retire(EpgRetired(source, it)) }
    }
    /** Execute up to 100 rows per statement (800 binds, below old Android's 999 limit).
     * One transaction per bounded batch; same primary key and INSERT OR IGNORE semantics.
     * Room's normal DAO path remains available for single rows.
     */
    fun append(rows: List<EpgProgrammeRow>) {
        if (rows.size < 2) { dao.append(rows); return }
        transaction {
            val sql = db.openHelper.writableDatabase
            val full = 100
            fun statement(count: Int) = sql.compileStatement(
                "INSERT OR IGNORE INTO epg_programmes " +
                    "(sourceId,generation,channelId,startMs,programmeId,endMs,title,description) VALUES " +
                    List(count) { "(?,?,?,?,?,?,?,?)" }.joinToString(","))
            fun insert(stmt: androidx.sqlite.db.SupportSQLiteStatement, start: Int, count: Int) {
                var bind = 1
                for (i in start until start + count) {
                    val row = rows[i]
                    stmt.bindString(bind++, row.sourceId)
                    stmt.bindString(bind++, row.generation)
                    stmt.bindString(bind++, row.channelId)
                    stmt.bindLong(bind++, row.startMs)
                    stmt.bindString(bind++, row.programmeId)
                    stmt.bindLong(bind++, row.endMs)
                    stmt.bindString(bind++, row.title)
                    val description = row.description
                    if (description == null) stmt.bindNull(bind++) else stmt.bindString(bind++, description)
                }
                stmt.executeInsert()
                stmt.clearBindings()
            }
            var offset = 0
            if (rows.size >= full) statement(full).use { stmt ->
                while (offset + full <= rows.size) {
                    insert(stmt, offset, full)
                    offset += full
                }
            }
            if (offset < rows.size) statement(rows.size - offset).use { stmt ->
                insert(stmt, offset, rows.size - offset)
            }
        }
    }
    fun appendNames(rows: List<EpgChannelNameRow>) = dao.appendNames(rows)
    fun publish(snapshot: EpgSnapshot, checkActive: () -> Unit) {
        transaction {
            checkActive()
            val old = dao.snapshot(snapshot.sourceId)
            if (old != null && old.generation != snapshot.generation)
                dao.retire(EpgRetired(old.sourceId, old.generation))
            dao.putSnapshot(snapshot)
            dao.unretire(snapshot.sourceId, snapshot.generation)
            checkActive()
        }
        changed()
        requestCleanup()
    }
    fun discard(source: String, generation: String) {
        transaction {
            if (dao.snapshot(source)?.generation != generation)
                dao.retire(EpgRetired(source, generation))
        }
        requestCleanup()
    }
    fun programmes(snapshot: EpgSnapshot, channel: String, from: Long, to: Long): List<EpgProgrammeRow> =
        transaction {
            if (dao.snapshot(snapshot.sourceId)?.generation != snapshot.generation) return@transaction emptyList()
            dao.programmes(snapshot.sourceId, snapshot.generation, channel, from, to)
        }
    /** Read a compatible published snapshot atomically, even while another generation imports. */
    fun readPublished(source: String, fingerprint: String, channel: String, from: Long, to: Long): List<EpgProgrammeRow> =
        transaction {
            val snapshot = dao.snapshot(source)?.takeIf { it.covers(fingerprint, from, to) }
                ?: return@transaction emptyList()
            dao.programmes(source, snapshot.generation, channel, from, to)
        }

    fun resolveChannel(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?): String? =
        matchChannel(snapshot, exact, names, manual).id

    // Access only inside a database transaction; generation keys prevent stale mappings.
    private var aliasKey: Pair<String, String>? = null
    private var aliasIndex: EpgAliasIndex? = null
    private fun index(snapshot: EpgSnapshot): EpgAliasIndex? {
        val key = snapshot.sourceId to snapshot.generation
        if (aliasKey == key) return aliasIndex
        val count = dao.aliasCount(snapshot.sourceId, snapshot.generation)
        aliasIndex = if (count in 1..30_000 && dao.aliasChars(snapshot.sourceId, snapshot.generation) <= 4_000_000L)
            EpgAliasIndex(dao.aliases(snapshot.sourceId, snapshot.generation)) else null
        aliasKey = key
        EpgDiagnostics.event(DiagnosticEvent.EPG_ALIAS_INDEX, DiagnosticField.ENTRIES to count.toLong(),
            DiagnosticField.SKIPPED to if (aliasIndex == null) 1L else 0L)
        return aliasIndex
    }

    private fun matchChannel(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?): EpgMatch {
        fun exists(id: String) = dao.hasChannel(snapshot.sourceId, snapshot.generation, id)
        if (manual != null) return if (exists(manual)) EpgMatch(manual, EpgMatchKind.MANUAL)
            else EpgMatch(null, EpgMatchKind.INVALID_MANUAL)
        val index = index(snapshot)
        if (exact != null && (index?.contains(exact) == true || exists(exact))) return EpgMatch(exact, EpgMatchKind.EXACT)
        if (index != null) {
            if (exact != null) index.folded(exact)?.let { return EpgMatch(it, EpgMatchKind.FOLDED_ID) }
            val byName = index.names(names)
            if (byName.kind != EpgMatchKind.MISSING) return byName
            return exact?.let { index.identifier(it) } ?: byName
        }
        // Case differences between M3U tvg-id and XMLTV channel id are common.
        // Never pick arbitrarily if more than one ID matches.
        if (exact != null) {
            val ids = dao.foldedIds(snapshot.sourceId, snapshot.generation, exact)
            if (ids.size == 1 && exists(ids.single())) return EpgMatch(ids.single(), EpgMatchKind.FOLDED_ID)
        }
        val normalized = names.map(GuideChannelNames::normalize).filter { it.isNotEmpty() }.distinct()
        val ids = if (normalized.isEmpty()) emptyList() else dao.matchNames(snapshot.sourceId, snapshot.generation, normalized)
        if (ids.size > 1) return EpgMatch(null, EpgMatchKind.AMBIGUOUS)
        val id = ids.singleOrNull()?.takeIf(::exists)
        return EpgMatch(id, if (id == null) EpgMatchKind.MISSING else EpgMatchKind.NAME)
    }

    fun coverage(snapshot: EpgSnapshot): EpgCoverage = transaction {
        verifySnapshot(snapshot)
        dao.coverage(snapshot.sourceId, snapshot.generation)
    }
    private fun verifySnapshot(snapshot: EpgSnapshot) {
        val current = dao.snapshot(snapshot.sourceId)
        if (current == null || current.generation != snapshot.generation || current.fingerprint != snapshot.fingerprint)
            throw CatalogChanged()
    }
    fun matchingStats(snapshot: EpgSnapshot, keys: List<app.lunatv.core.GuideChannelKey>,
                      input: GuideInput, overrides: Map<String, String>, now: Long): EpgMatchingStats = transaction {
        verifySnapshot(snapshot)
        var result = EpgMatchingStats()
        val from = now - input.offsetMs
        val to = from + 24 * 3600000L
        for (key in keys) {
            val match = matchChannel(snapshot, input.ids[key], input.names[key].orEmpty(), overrides[key.mediaId])
            val has = match.id?.let { dao.hasProgramme(snapshot.sourceId, snapshot.generation, it, from, to) } ?: false
            val rawId = input.ids[key]
            val title = input.names[key]?.lastOrNull()?.take(100)
            val example = title?.let { "$it [tvg-id: " + (rawId?.take(100) ?: "—") + "]" }
            result = result.add(match, has, rawId != null, example,
                rawId?.let { GuideChannelNames.textualId(it) != null } == true)
        }
        result
    }
    fun channelIcon(scope: String, fingerprint: String, exact: String?, names: List<String>, manual: String?, shared: Boolean): String? = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction null
        val id = (if (shared) resolveChannel(snapshot, exact, names, manual) else exact) ?: return@transaction null
        app.lunatv.core.ArtworkPolicy.url(dao.icon(scope, snapshot.generation, id))
    }
    fun searchChannels(scope: String, fingerprint: String, query: String): List<EpgChannelChoice> = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction emptyList()
        dao.searchNames(scope, snapshot.generation, GuideChannelNames.normalize(query), query.trim().take(512).lowercase(java.util.Locale.ROOT))
            .map { EpgChannelChoice(it.channelId, it.name ?: it.fallback) }
    }
    fun readResolved(scope: String, fingerprint: String, exact: String?, names: List<String>, manual: String?,
                     from: Long, to: Long): List<EpgProgrammeRow> = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.covers(fingerprint, from, to) } ?: return@transaction emptyList()
        val id = resolveChannel(snapshot, exact, names, manual) ?: return@transaction emptyList()
        dao.programmes(scope, snapshot.generation, id, from, to)
    }

    /** Read a complete batch from exactly one published generation; never take import mutex. */
    fun readSchedules(scope: String, fingerprint: String, from: Long, to: Long,
                      keys: List<app.lunatv.core.GuideChannelKey>, input: GuideInput,
                      overrides: Map<String, String>): Pair<EpgSnapshot, List<app.lunatv.core.GuideSchedule>>? = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.covers(fingerprint, from, to) }
            ?: return@transaction null
        val schedules = keys.map { key ->
            val id = if (input.shared) resolveChannel(snapshot, input.ids[key], input.names[key].orEmpty(),
                overrides[key.mediaId]) else input.ids[key]
            val rows = if (id == null) emptyList() else dao.programmes(scope, snapshot.generation, id, from, to)
            app.lunatv.core.GuideSchedule(key, rows.map {
                app.lunatv.core.GuideProgramme(key, it.programmeId, it.startMs + input.offsetMs,
                    it.endMs + input.offsetMs, it.title, it.description)
            })
        }
        snapshot to schedules
    }

    private fun retirePublished(source: String) {
        dao.snapshot(source)?.let { dao.retire(EpgRetired(source, it.generation)) }
        dao.deleteSnapshot(source)
    }

    fun clear(source: String? = null) {
        transaction {
            val ids = if (source == null) dao.publishedSources() else listOf(source)
            if (source == null) failures.clear() else failures.remove(source)
            ids.forEach(::retirePublished)
        }
        mutableProgress.value = null
        changed()
        requestCleanup()
    }

    fun prune(keep: Set<String>) {
        transaction {
            failures.keys.retainAll(keep)
            dao.publishedSources().filterNot { it in keep }.forEach(::retirePublished)
        }
        requestCleanup()
    }
}
