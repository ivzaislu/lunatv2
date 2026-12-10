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
    val startMs: Long, val endMs: Long, val loadedMs: Long,
    val storedEntries: Long? = null, val storedChannels: Int? = null,
    val firstProgrammeMs: Long? = null, val lastProgrammeMs: Long? = null,
    val bindingRevision: String? = null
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
    val title: String, val description: String?, val catchupId: String? = null
)

@Entity(tableName = "epg_channel_names",
    primaryKeys = ["sourceId", "generation", "channelId", "normalized"],
    indices = [Index(value = ["sourceId", "generation", "normalized"])])
internal class EpgChannelNameRow(val sourceId: String, val generation: String,
    val channelId: String, val normalized: String, val label: String, val iconUrl: String? = null, val feedPriority: Int? = null)

/** Derived match, not a programme or a copy of the channel catalogue. */
@Entity(tableName = "epg_bindings", primaryKeys = ["scope", "revision", "inputKey"])
internal class EpgStoredBinding(val scope: String, val revision: String, val inputKey: String,
                                val channelId: String?, val kind: String)

internal class EpgChannelChoice(val channelId: String, val label: String, val feedScope: String? = null) {
    override fun toString() = "EpgChannelChoice(redacted)"
}

internal class EpgChannelSearchRow(val channelId: String, val name: String?, val fallback: String)

/** Staging and retired generations are tracked durably. A published generation
 * has no marker. The importer holds the shared mutex from begin to discard.
 */
@Entity(tableName = "epg_retired", primaryKeys = ["sourceId", "generation"])
internal class EpgRetired(val sourceId: String, val generation: String)

/** The global snapshot is a small manifest over independently published feeds. */
@Entity(tableName = "epg_members", primaryKeys = ["manifest","priority"],
    indices = [Index(value = ["sourceId","generation"])])
internal data class EpgMember(val manifest: String, val priority: Int, val sourceId: String, val generation: String,
                              val bindingRevision: String? = null)
internal data class EpgManifestMatch(val channelId: String, val priority: Int)
internal data class EpgManifestOwner(val channelId: String, val sourceId: String, val generation: String)
internal data class EpgStoredStats(val entries: Long, val channels: Int, val firstMs: Long?, val lastMs: Long?)

internal class EpgIconRow(val channelId: String, val iconUrl: String?)
internal data class EpgBindingPreloadResult(val bindings: Int, val icons: Int)

@Dao
internal interface EpgCacheDao {
    @Query("SELECT * FROM epg_bindings WHERE scope=:scope AND revision=:revision AND inputKey=:key")
    fun binding(scope: String, revision: String, key: String): EpgStoredBinding?
    @Query("SELECT * FROM epg_bindings WHERE scope=:scope AND revision=:revision AND inputKey IN (:keys)")
    fun savedBindings(scope: String, revision: String, keys: List<String>): List<EpgStoredBinding>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putBinding(row: EpgStoredBinding)
    @Query("DELETE FROM epg_bindings WHERE scope=:scope AND revision!=:revision AND revision NOT LIKE 'selected:%'")
    fun pruneBindings(scope: String, revision: String)
    // Exact/manual positive matches need only the same raw ID, not identical names.
    @Query("""INSERT OR IGNORE INTO epg_bindings(scope,revision,inputKey,channelId,kind)
        SELECT b.scope,:next,b.inputKey,b.channelId,b.kind FROM epg_bindings b
        WHERE b.scope=:scope AND b.revision=:previous AND b.kind IN ('EXACT','MANUAL')
        AND EXISTS (SELECT 1 FROM epg_members m JOIN epg_channel_names n
          ON n.sourceId=m.sourceId AND n.generation=m.generation
          WHERE m.manifest=:manifest AND n.channelId=b.channelId AND n.normalized='')""")
    fun carryDirectBindings(scope: String, previous: String, next: String, manifest: String)
    @Query("DELETE FROM epg_bindings WHERE scope=:scope")
    fun deleteBindings(scope: String)
    @Query("DELETE FROM epg_bindings WHERE rowid IN (SELECT rowid FROM epg_bindings ORDER BY rowid DESC LIMIT -1 OFFSET 100000)")
    fun trimBindings()
    @Query("SELECT COUNT(*) FROM epg_bindings")
    fun bindingCount(): Int

    @Insert
    fun putMembers(rows: List<EpgMember>)
    @Query("SELECT * FROM epg_members WHERE manifest = :manifest ORDER BY priority")
    fun members(manifest: String): List<EpgMember>
    @Query("DELETE FROM epg_members WHERE manifest != :keep")
    fun deleteOtherMembers(keep: String)
    @Query("DELETE FROM epg_members")
    fun deleteMembers()
    @Query("""SELECT m.* FROM epg_members m CROSS JOIN epg_channel_names n
        ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND n.channelId=:id AND n.normalized='' ORDER BY m.priority LIMIT 1""")
    fun owner(manifest: String, id: String): EpgMember?
    @Query("""SELECT n.channelId,m.sourceId,m.generation FROM epg_members m CROSS JOIN epg_channel_names n
        ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND n.channelId IN (:ids) AND n.normalized='' ORDER BY m.priority""")
    fun manifestOwners(manifest: String, ids: List<String>): List<EpgManifestOwner>
    // Suppress aliases of duplicate raw IDs owned by an earlier member.
    @Query("""SELECT n.sourceId,n.generation,n.channelId,n.normalized,n.label,NULL AS iconUrl,m.priority AS feedPriority
        FROM epg_members m JOIN epg_channel_names n ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND NOT EXISTS (
          SELECT 1 FROM epg_members earlier JOIN epg_channel_names e
            ON e.sourceId=earlier.sourceId AND e.generation=earlier.generation
          WHERE earlier.manifest=m.manifest AND earlier.priority<m.priority AND e.channelId=n.channelId AND e.normalized='')
        LIMIT 30001""")
    fun manifestAliases(manifest: String): List<EpgChannelNameRow>
    @Query("""SELECT DISTINCT n.channelId,m.priority FROM epg_members m JOIN epg_channel_names n
        ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND n.normalized IN (:names)
        AND NOT EXISTS (SELECT 1 FROM epg_members earlier JOIN epg_channel_names e
          ON e.sourceId=earlier.sourceId AND e.generation=earlier.generation
          WHERE earlier.manifest=m.manifest AND earlier.priority<m.priority AND e.channelId=n.channelId AND e.normalized='')
        ORDER BY m.priority LIMIT 2""")
    fun manifestMatches(manifest: String, names: List<String>): List<EpgManifestMatch>
    // Filter ownership BEFORE LIMIT, relative to the playlist's selected feeds.
    @Query("""SELECT DISTINCT n.channelId FROM epg_members m CROSS JOIN epg_channel_names n
        ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND m.priority=:priority AND n.normalized IN (:names)
        AND NOT EXISTS (SELECT 1 FROM epg_members earlier CROSS JOIN epg_channel_names e
          ON e.sourceId=earlier.sourceId AND e.generation=earlier.generation
          WHERE earlier.manifest=m.manifest AND earlier.priority<m.priority
            AND earlier.sourceId IN (:scopes) AND e.channelId=n.channelId AND e.normalized='')
        LIMIT 2""")
    fun selectedMemberMatches(manifest: String, priority: Int, scopes: List<String>, names: List<String>): List<String>

    @Query("""SELECT DISTINCT n.channelId,m.priority FROM epg_members m CROSS JOIN epg_channel_names n
        ON n.sourceId=m.sourceId AND n.generation=m.generation
        WHERE m.manifest=:manifest AND m.sourceId IN (:scopes) AND n.normalized IN (:names)
        AND NOT EXISTS (SELECT 1 FROM epg_members earlier CROSS JOIN epg_channel_names e
          ON e.sourceId=earlier.sourceId AND e.generation=earlier.generation
          WHERE earlier.manifest=m.manifest AND earlier.priority<m.priority
            AND earlier.sourceId IN (:scopes) AND e.channelId=n.channelId AND e.normalized='')
        ORDER BY m.priority LIMIT 2""")
    fun selectedManifestMatches(manifest: String, scopes: List<String>, names: List<String>): List<EpgManifestMatch>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun retire(row: EpgRetired)
    @Query("DELETE FROM epg_retired WHERE sourceId = :source AND generation = :generation")
    fun unretire(source: String, generation: String)
    @Query("SELECT r.* FROM epg_retired r WHERE NOT EXISTS (SELECT 1 FROM epg_members m WHERE m.sourceId=r.sourceId AND m.generation=r.generation) ORDER BY r.sourceId,r.generation LIMIT 1")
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
    @Query("SELECT channelId, iconUrl FROM epg_channel_names WHERE sourceId=:source AND generation=:generation AND normalized='' AND channelId IN (:ids)")
    fun iconRows(source: String, generation: String, ids: List<String>): List<EpgIconRow>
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
    @Query("""SELECT n.channelId FROM epg_channel_names n
        WHERE n.sourceId=:source AND n.generation=:generation AND n.normalized='' AND n.channelId IN (:ids)
        AND EXISTS(SELECT 1 FROM epg_programmes p WHERE p.sourceId=n.sourceId AND p.generation=n.generation
            AND p.channelId=n.channelId AND p.startMs < :to AND p.endMs > :from)""")
    fun channelsWithProgramme(source: String, generation: String, ids: List<String>, from: Long, to: Long): List<String>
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
    @Query("SELECT COUNT(*) AS entries, COUNT(DISTINCT channelId) AS channels, MIN(startMs) AS firstMs, MAX(endMs) AS lastMs FROM epg_programmes WHERE sourceId=:source AND generation=:generation")
    fun storedStats(source: String, generation: String): EpgStoredStats
    @Query("SELECT COUNT(DISTINCT channelId) FROM epg_programmes WHERE sourceId = :source AND generation = :generation")
    fun countChannels(source: String, generation: String): Int
    @Query("SELECT * FROM epg_snapshots WHERE sourceId = :source")
    fun snapshot(source: String): EpgSnapshot?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putSnapshot(snapshot: EpgSnapshot)
    @Query("UPDATE epg_snapshots SET fingerprint=:next WHERE sourceId=:source AND generation=:generation AND fingerprint=:previous")
    fun adoptFingerprint(source: String, generation: String, previous: String, next: String): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun append(rows: List<EpgProgrammeRow>)
    @Query("""SELECT * FROM epg_programmes WHERE sourceId = :source AND generation = :generation
        AND channelId = :channel AND startMs < :to AND endMs > :from
        ORDER BY startMs, endMs, programmeId LIMIT 512""")
    fun programmes(source: String, generation: String, channel: String, from: Long, to: Long): List<EpgProgrammeRow>
    @Query("""SELECT * FROM epg_programmes WHERE sourceId=:source AND generation=:generation AND channelId=:channel
        AND startMs>=:from AND startMs<:to ORDER BY startMs,endMs,programmeId LIMIT 1""")
    fun nextProgramme(source: String, generation: String, channel: String, from: Long, to: Long): EpgProgrammeRow?
    @Query("SELECT * FROM epg_programmes WHERE sourceId = :source AND generation = :generation AND channelId IN (:channels) AND startMs < :to AND endMs > :from ORDER BY channelId, startMs, endMs, programmeId LIMIT :limit")
    fun programmeBatch(source: String, generation: String, channels: List<String>, from: Long, to: Long, limit: Int): List<EpgProgrammeRow>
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
@Database(entities = [EpgSnapshot::class, EpgProgrammeRow::class, EpgChannelNameRow::class, EpgRetired::class, EpgMember::class, EpgStoredBinding::class], version = 9, exportSchema = false)
internal abstract class EpgCacheDatabase : RoomDatabase() {
    abstract fun epg(): EpgCacheDao
    companion object {
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE epg_members ADD COLUMN bindingRevision TEXT")
            }
        }
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE epg_snapshots ADD COLUMN bindingRevision TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS epg_bindings (scope TEXT NOT NULL, revision TEXT NOT NULL, inputKey TEXT NOT NULL, channelId TEXT, kind TEXT NOT NULL, PRIMARY KEY(scope,revision,inputKey))")
            }
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE epg_programmes ADD COLUMN catchupId TEXT")
            }
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS epg_members (manifest TEXT NOT NULL, priority INTEGER NOT NULL, sourceId TEXT NOT NULL, generation TEXT NOT NULL, PRIMARY KEY(manifest,priority))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_epg_members_sourceId_generation ON epg_members(sourceId,generation)")
                db.execSQL("ALTER TABLE epg_snapshots ADD COLUMN storedEntries INTEGER")
                db.execSQL("ALTER TABLE epg_snapshots ADD COLUMN storedChannels INTEGER")
                db.execSQL("ALTER TABLE epg_snapshots ADD COLUMN firstProgrammeMs INTEGER")
                db.execSQL("ALTER TABLE epg_snapshots ADD COLUMN lastProgrammeMs INTEGER")
            }
        }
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
    internal fun guideSelectionChanged() { changed() }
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

    /** Manual diagnostics only. Never open a cold database, wait for the
     * importer, scan programme rows, checkpoint or change SQLite settings. */
    suspend fun diskDiagnostics(file: java.io.File): EpgDiskSnapshot? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (!db.isOpen || !mutex.tryLock()) return@withContext null
            try {
                val snapshot = readEpgDiskSnapshot(db.openHelper.readableDatabase, file)
                if (snapshot != null) EpgDiagnostics.event(DiagnosticEvent.EPG_DISK_SNAPSHOT,
                    DiagnosticField.PAGE_SIZE to snapshot.pageSize,
                    DiagnosticField.PAGES to snapshot.pages,
                    DiagnosticField.FREE_PAGES to snapshot.freePages,
                    DiagnosticField.BYTES to snapshot.fileBytes,
                    DiagnosticField.WAL_BYTES to snapshot.walBytes,
                    DiagnosticField.AVAILABLE_BYTES to snapshot.availableBytes,
                    DiagnosticField.ENTRIES to snapshot.knownEntries,
                    DiagnosticField.SNAPSHOTS to snapshot.snapshots,
                    DiagnosticField.UNKNOWN_COUNTS to snapshot.unknownCounts,
                    DiagnosticField.RETIRED to snapshot.retired,
                    DiagnosticField.AUTO_VACUUM to snapshot.autoVacuum)
                snapshot
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            finally { mutex.unlock() }
        }

    private val legacyIdentityLock = Mutex()
    private data class LegacyIdentity(val source: String, val generation: String, val previous: String, val next: String)
    private val checkedLegacyIdentities = android.util.LruCache<LegacyIdentity, Boolean>(64)

    /** Old automatic Xtream snapshots used a hash of the authenticated URL.
     * Upgrade only a verified exact match, without replacing schedule rows.
     * An already upgraded/current/missing snapshot never invokes the callback. */
    suspend fun adoptLegacyAutomatic(source: String, next: String, legacyFingerprint: suspend () -> String) {
        require(next.startsWith("auto:v1:"))
        fun candidate() = dao.snapshot(source)?.takeUnless { it.fingerprint.startsWith("auto:") }
        val old = candidate() ?: return
        val key = LegacyIdentity(source, old.generation, old.fingerprint, next)
        if (checkedLegacyIdentities.get(key) != null) return
        legacyIdentityLock.withLock {
            val current = candidate() ?: return@withLock
            val check = LegacyIdentity(source, current.generation, current.fingerprint, next)
            if (checkedLegacyIdentities.get(check) != null) return@withLock
            // Do not hold a DB transaction or the import mutex across credential access.
            if (legacyFingerprint() == current.fingerprint) transaction {
                dao.adoptFingerprint(source, current.generation, current.fingerprint, next)
            }
            checkedLegacyIdentities.put(check, true)
        }
    }
    // Staging is immutable at this point; caller holds import mutex. Single read query,
    // not a long write transaction, and no counting on the publication path afterwards.
    fun storedStats(source: String, generation: String) = dao.storedStats(source, generation)
    fun counts(source: String, fingerprint: String): Pair<Long, Int>? = transaction {
        val snapshot = dao.snapshot(source)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction null
        if (snapshot.storedEntries != null && snapshot.storedChannels != null)
            return@transaction snapshot.storedEntries to snapshot.storedChannels
        val members = members(snapshot)
        if (members.isEmpty()) dao.countProgrammes(source, snapshot.generation) to dao.countChannels(source, snapshot.generation)
        else members.sumOf { dao.countProgrammes(it.sourceId, it.generation) } to
            members.sumOf { dao.countChannels(it.sourceId, it.generation) }
    }
    private val cleanupSignal = Channel<Unit>(Channel.CONFLATED)
    private fun requestCleanup() { cleanupSignal.trySend(Unit) }
    init {
        importScope?.launch {
            // Give the initial published EPG read priority over retired-generation deletes.
            delay(3_000)
            requestCleanup() // resume work after a previous process was killed
            for (signal in cleanupSignal) {
                val trace = EpgWorkTrace(EpgWorkKind.CLEANUP)
                var removed = 0L
                var outcome = EpgWorkOutcome.COMPLETE
                try {
                    val started = System.nanoTime()
                    while (true) {
                        trace.step(EpgWorkPhase.WAIT_MUTEX, removed)
                        val batch = mutex.withLock {
                            trace.step(EpgWorkPhase.SQL, removed)
                            cleanupRetiredBatch()
                        } ?: break
                        removed += batch
                        delay(25) // release the writer and give readers/imports a turn
                    }
                    if (removed > 0) EpgDiagnostics.event(DiagnosticEvent.EPG_CLEANUP_DONE,
                        DiagnosticField.ENTRIES to removed,
                        DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
                } catch (e: CancellationException) {
                    outcome = EpgWorkOutcome.CANCELED
                    throw e
                } catch (_: Exception) {
                    outcome = EpgWorkOutcome.FAILED
                    EpgDiagnostics.event(DiagnosticEvent.EPG_CLEANUP_FAILED)
                } finally { trace.finish(outcome, removed) }
                if (outcome == EpgWorkOutcome.FAILED) {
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
                    "(sourceId,generation,channelId,startMs,programmeId,endMs,title,description,catchupId) VALUES " +
                    List(count) { "(?,?,?,?,?,?,?,?,?)" }.joinToString(","))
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
                    val catchupId = row.catchupId
                    if (catchupId == null) stmt.bindNull(bind++) else stmt.bindString(bind++, catchupId)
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
    /** Calculated once during a shared XMLTV import, from the stored channel rows
     * (including the sentinel for each channel with programmes). Schedule dates,
     * descriptions and icons cannot change the matching result. No full row list. */
    fun bindingRevision(scope: String, generation: String, checkActive: () -> Unit): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun add(value: String?) {
            if (value == null) { digest.update(0.toByte()); return }
            digest.update(1.toByte())
            val bytes = value.toByteArray(Charsets.UTF_8)
            val size = bytes.size
            for (shift in listOf(24,16,8,0)) digest.update((size ushr shift).toByte())
            digest.update(bytes)
        }
        add("epg.channel.metadata.v1")
        db.query(androidx.sqlite.db.SimpleSQLiteQuery(
            "SELECT channelId,normalized,label,feedPriority FROM epg_channel_names WHERE sourceId=? AND generation=? ORDER BY channelId,normalized",
            arrayOf(scope, generation))).use { cursor ->
            var count = 0
            while (cursor.moveToNext()) {
                if (count++ % 128 == 0) checkActive()
                for (column in 0..3) add(if (cursor.isNull(column)) null else cursor.getString(column))
            }
        }
        checkActive()
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    // One identity per publication and feed selection, rather than SHA-256
    // and member filtering on every already cached channel match.
    private data class MatchRevisionKey(val source: String, val generation: String, val fingerprint: String,
                                        val metadata: String?, val scopes: Set<String>?)
    private data class MatchIdentity(val revision: String, val selection: String?)
    private val matchIdentities = android.util.LruCache<MatchRevisionKey, MatchIdentity>(64)
    private fun matchingIdentity(snapshot: EpgSnapshot, scopes: Set<String>?): MatchIdentity {
        val key = MatchRevisionKey(snapshot.sourceId, snapshot.generation, snapshot.fingerprint,
            snapshot.bindingRevision, scopes)
        matchIdentities.get(key)?.let { return it }
        val value = MatchIdentity(computeMatchingRevision(snapshot, scopes),
            scopes?.let { app.lunatv.core.PlaylistIdentity.digest("epg.selection.v1", *it.sorted().toTypedArray()) })
        matchIdentities.put(key.copy(scopes = scopes?.toSet()), value)
        return value
    }
    private fun matchingRevision(snapshot: EpgSnapshot, scopes: Set<String>? = null): String =
        matchingIdentity(snapshot, scopes).revision

    private fun computeMatchingRevision(snapshot: EpgSnapshot, scopes: Set<String>?): String {
        if (scopes != null) {
            // Relative order of selected members matters, not changes to excluded feeds.
            // The member records refer to the published generations, never to a newer
            // feed snapshot that has not yet been published in the manifest.
            val parts = selectedMembers(snapshot, scopes)
            if (parts.isNotEmpty()) return "selected:" + app.lunatv.core.PlaylistIdentity.digest(
                "epg.selected.metadata.v1", *parts.flatMap { member ->
                    listOf(member.sourceId, member.bindingRevision ?: member.generation)
                }.toTypedArray())
        }
        return app.lunatv.core.PlaylistIdentity.digest("epg.matching.v1", snapshot.fingerprint,
            snapshot.bindingRevision ?: snapshot.generation)
    }

    fun publish(snapshot: EpgSnapshot, notify: Boolean = true, checkActive: () -> Unit) {
        transaction {
            checkActive()
            val old = dao.snapshot(snapshot.sourceId)
            if (old != null && old.generation != snapshot.generation)
                dao.retire(EpgRetired(old.sourceId, old.generation))
            dao.putSnapshot(snapshot)
            if (snapshot.sourceId == GLOBAL_EPG_SCOPE) {
                dao.deleteMembers()
                if (old == null || matchingRevision(old) != matchingRevision(snapshot))
                    dao.pruneBindings(snapshot.sourceId, matchingRevision(snapshot))
            }
            dao.unretire(snapshot.sourceId, snapshot.generation)
            checkActive()
        }
        if (notify) changed()
        requestCleanup()
    }
    fun discard(source: String, generation: String) {
        transaction {
            if (dao.snapshot(source)?.generation != generation)
                dao.retire(EpgRetired(source, generation))
        }
        requestCleanup()
    }
    private var memberKey: String? = null
    private var memberRows: List<EpgMember> = emptyList()
    private fun members(snapshot: EpgSnapshot): List<EpgMember> {
        if (snapshot.sourceId != GLOBAL_EPG_SCOPE) return emptyList()
        if (memberKey != snapshot.generation) {
            memberRows = dao.members(snapshot.generation)
            memberKey = snapshot.generation
        }
        return memberRows
    }

    fun isManifest(snapshot: EpgSnapshot) = transaction { members(snapshot).isNotEmpty() }

    /** Caller holds import mutex. Only metadata changes; programme rows stay in their feed.
     * Each member is a specific generation, so even process death between feed and manifest
     * publication cannot expose partially written data or retire a referenced generation.
     */
    fun publishManifest(fingerprint: String, feeds: List<Pair<Int, EpgSnapshot>>,
                        checkActive: () -> Unit): EpgSnapshot {
        require(feeds.isNotEmpty())
        var updated = false
        val snapshot = transaction {
            checkActive()
            val old = dao.snapshot(GLOBAL_EPG_SCOPE)
            val generation = UUID.randomUUID().toString()
            val rows = feeds.map { (priority, feed) ->
                check(dao.snapshot(feed.sourceId)?.generation == feed.generation)
                EpgMember(generation, priority, feed.sourceId, feed.generation, feed.bindingRevision)
            }
            val start = feeds.maxOf { it.second.startMs }
            val end = feeds.minOf { it.second.endMs }
            val loaded = feeds.minOf { it.second.loadedMs }
            check(start < end)
            if (old != null && old.fingerprint == fingerprint && old.startMs == start &&
                old.endMs == end && old.loadedMs == loaded &&
                members(old).map { Triple(it.priority,it.sourceId,it.generation) } ==
                rows.map { Triple(it.priority,it.sourceId,it.generation) }) return@transaction old
            val next = EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, start, end, loaded,
                feeds.sumOf { it.second.storedEntries ?: dao.countProgrammes(it.second.sourceId, it.second.generation) },
                feeds.sumOf { it.second.storedChannels ?: dao.countChannels(it.second.sourceId, it.second.generation) },
                feeds.mapNotNull { it.second.firstProgrammeMs }.minOrNull(),
                feeds.mapNotNull { it.second.lastProgrammeMs }.maxOrNull(),
                app.lunatv.core.PlaylistIdentity.digest("epg.manifest.metadata.v1", *rows.sortedBy { it.priority }.flatMap { row ->
                    listOf(row.priority.toString(), row.sourceId, row.bindingRevision ?: row.generation)
                }.toTypedArray()))
            if (old != null) dao.retire(EpgRetired(old.sourceId, old.generation))
            dao.putMembers(rows)
            dao.putSnapshot(next)
            val nextRevision = matchingRevision(next)
            val oldRevision = old?.let { matchingRevision(it) }
            if (oldRevision != nextRevision) {
                // Carry only direct positives for which the new manifest has the ID.
                // Never carry fuzzy, ambiguous or missing matches across changed inputs.
                if (oldRevision != null) dao.carryDirectBindings(GLOBAL_EPG_SCOPE, oldRevision, nextRevision, generation)
                dao.pruneBindings(GLOBAL_EPG_SCOPE, nextRevision)
            }
            dao.deleteOtherMembers(generation)
            checkActive()
            updated = true
            next
        }
        if (updated) changed()
        requestCleanup()
        return snapshot
    }

    private data class OwnerKey(val generation: String, val id: String, val scopes: Set<String>?)
    private data class OwnerValue(val location: Pair<String, String>?)
    private val owners = object : android.util.LruCache<OwnerKey, OwnerValue>(256 * 1024) {
        override fun sizeOf(key: OwnerKey, value: OwnerValue): Int = 128 + 2 * (
            key.generation.length + key.id.length + key.scopes.orEmpty().sumOf { it.length + 16 } +
                (value.location?.first?.length ?: 0) + (value.location?.second?.length ?: 0))
    }
    internal fun ownerCacheHits(): Int = owners.hitCount()

    private fun location(snapshot: EpgSnapshot, id: String): Pair<String,String>? =
        if (members(snapshot).isEmpty()) snapshot.sourceId to snapshot.generation
        else if (aliasKey == (snapshot.sourceId to snapshot.generation) && aliasIndex != null) aliasOwners[id]
        else rememberedOwner(snapshot, id, null) {
            dao.owner(snapshot.generation, id)?.let { it.sourceId to it.generation }
        }

    private fun rememberedOwner(snapshot: EpgSnapshot, id: String, scopes: Set<String>?,
                                compute: () -> Pair<String, String>?): Pair<String, String>? {
        val key = OwnerKey(snapshot.generation, id, scopes)
        owners.get(key)?.let { return it.location }
        val value = compute()
        owners.put(key.copy(scopes = scopes?.toSet()), OwnerValue(value))
        return value
    }

    // Icon URLs already live in XMLTV metadata. Retain only recently resolved
    // URLs (including absent icons), never create a second persistent URL store.
    private data class IconKey(val scope: String, val generation: String, val id: String,
                               val selectedScopes: Set<String>?, val shared: Boolean)
    private data class IconValue(val url: String?)
    private val icons = object : android.util.LruCache<IconKey, IconValue>(512 * 1024) {
        override fun sizeOf(key: IconKey, value: IconValue): Int = 128 + 2 * (
            key.scope.length + key.generation.length + key.id.length +
                key.selectedScopes.orEmpty().sumOf { it.length + 16 } + (value.url?.length ?: 0))
        fun putSpare(key: IconKey, value: IconValue): Boolean = synchronized(this) {
            if (get(key) != null || sizeOf(key, value) > maxSize() - size()) false
            else { put(key, value); true }
        }
    }
    internal fun iconCacheHits(): Int = icons.hitCount()

    private val visibleWindows = EpgWindowCache()
    fun windowStats() = visibleWindows.stats()
    fun trimWindows() = visibleWindows.clear()
    /** Release derived RAM only; serialize alias/binding changes with existing DB readers. */
    fun trimMemory() {
        visibleWindows.clear()
        if (!db.isOpen) return
        transaction {
            bindings.clear()
            icons.evictAll()
            owners.evictAll()
            matchIdentities.evictAll()
            aliasKey = null
            aliasIndex = null
            aliasOwners = emptyMap()
            memberKey = null
            memberRows = emptyList()
            visibleWindows.clear()
        }
    }
    private fun windowRows(scope: String, generation: String, id: String, from: Long, to: Long): List<EpgProgrammeRow> {
        val key = EpgWindowCache.Key(scope, generation, id, from, to)
        val plan = visibleWindows.plan(key)
        if (plan.missing.isEmpty()) return plan.rows
        val parts = plan.missing.map { dao.programmes(scope, generation, id, it.from, it.to) }
        val rows = if (plan.rows.isEmpty() && parts.size == 1) parts.single()
            else visibleWindows.merge(key, listOf(plan.rows) + parts)
        visibleWindows.put(key, rows)
        return rows
    }
    private fun rowsFor(snapshot: EpgSnapshot, id: String, from: Long, to: Long): List<EpgProgrammeRow> =
        location(snapshot, id)?.let { (scope, generation) -> windowRows(scope, generation, id, from, to) }.orEmpty()

    // All selection reads use the same published manifest and feed generations.
    // No second import or copy of XMLTV. Exact ID wins across selected members;
    // weaker matching respects configured feed priority and rejects ambiguity.
    private fun selectedMembers(snapshot: EpgSnapshot, scopes: Set<String>) =
        members(snapshot).filter { it.sourceId in scopes }

    private fun selectedLocation(snapshot: EpgSnapshot, id: String, scopes: Set<String>?): Pair<String, String>? =
        if (scopes == null) location(snapshot, id)
        else rememberedOwner(snapshot, id, scopes) {
            selectedMembers(snapshot, scopes).firstOrNull {
                dao.hasChannel(it.sourceId, it.generation, id)
            }?.let { it.sourceId to it.generation }
        }

    private fun selectedMatch(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?,
                              scopes: Set<String>?): EpgMatch {
        if (scopes == null) return matchChannel(snapshot, exact, names, manual)
        return rememberedMatch(snapshot, exact, names, manual, scopes) {
            computeSelectedMatch(snapshot, exact, names, manual, scopes)
        }
    }

    private fun computeSelectedMatch(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?,
                                     scopes: Set<String>): EpgMatch {
        val parts = selectedMembers(snapshot, scopes)
        if (parts.isEmpty()) return EpgMatch(null,
            if (manual != null) EpgMatchKind.INVALID_MANUAL else EpgMatchKind.MISSING)
        fun exists(id: String) = selectedLocation(snapshot, id, scopes) != null
        if (manual != null) return if (exists(manual)) EpgMatch(manual, EpgMatchKind.MANUAL)
            else EpgMatch(null, EpgMatchKind.INVALID_MANUAL)
        if (exact != null && exists(exact)) return EpgMatch(exact, EpgMatchKind.EXACT)
        if (exact != null && exact.any { it in 'a'..'z' || it in 'A'..'Z' }) for (part in parts) {
            val ids = dao.foldedIds(part.sourceId, part.generation, exact).filter {
                selectedLocation(snapshot, it, scopes) == (part.sourceId to part.generation)
            }
            if (ids.size > 1) return EpgMatch(null, EpgMatchKind.AMBIGUOUS)
            if (ids.size == 1) return EpgMatch(ids.single(), EpgMatchKind.FOLDED_ID)
        }
        return matchSqlNames(snapshot, parts, names)
    }

    /** Bounded indexed name queries for selected feeds and large manifests.
     * Only a single exact normalized label may skip an ambiguous earlier feed
     * in favour of a unique later match. Never choose between duplicate IDs. */
    private fun matchSqlNames(snapshot: EpgSnapshot, parts: List<EpgMember>, names: List<String>): EpgMatch {
        val scopes = parts.map { it.sourceId }
        fun tier(keys: List<String>, kind: EpgMatchKind, skipAmbiguous: Boolean = false): EpgMatch {
            if (keys.isEmpty()) return EpgMatch(null, EpgMatchKind.MISSING)
            if (parts.isEmpty()) {
                val ids = dao.matchNames(snapshot.sourceId, snapshot.generation, keys)
                return when (ids.size) {
                    0 -> EpgMatch(null, EpgMatchKind.MISSING)
                    1 -> ids.single().takeIf { existsFor(snapshot, it) }?.let { EpgMatch(it, kind) }
                        ?: EpgMatch(null, EpgMatchKind.MISSING)
                    else -> EpgMatch(null, EpgMatchKind.AMBIGUOUS)
                }
            }
            val matches = dao.selectedManifestMatches(snapshot.generation, scopes, keys)
            val first = matches.firstOrNull() ?: return EpgMatch(null, EpgMatchKind.MISSING)
            if (matches.count { it.priority == first.priority } == 1) return EpgMatch(first.channelId, kind)
            if (skipAmbiguous) for (part in parts) {
                if (part.priority <= first.priority) continue
                val ids = dao.selectedMemberMatches(snapshot.generation, part.priority, scopes, keys)
                if (ids.size == 1) return EpgMatch(ids.single(), kind)
            }
            return EpgMatch(null, EpgMatchKind.AMBIGUOUS)
        }
        val strict = names.map(GuideChannelNames::normalize).filter { it.isNotEmpty() }.distinct()
        val byName = tier(strict, EpgMatchKind.NAME, skipAmbiguous = strict.size == 1)
        if (byName.kind != EpgMatchKind.MISSING) return byName
        for (keys in GuideChannelNames.indexedFallbackTiers(names)) {
            val result = tier(keys, EpgMatchKind.RELAXED)
            if (result.kind != EpgMatchKind.MISSING) return result
        }
        return EpgMatch(null, EpgMatchKind.MISSING)
    }
    private fun selectedRows(snapshot: EpgSnapshot, id: String, from: Long, to: Long, scopes: Set<String>?) =
        selectedLocation(snapshot, id, scopes)?.let { (scope, generation) ->
            windowRows(scope, generation, id, from, to)
        }.orEmpty()

    private fun existsFor(snapshot: EpgSnapshot, id: String): Boolean =
        location(snapshot, id)?.let { (scope, generation) -> dao.hasChannel(scope, generation, id) } ?: false

    fun programmes(snapshot: EpgSnapshot, channel: String, from: Long, to: Long): List<EpgProgrammeRow> =
        transaction {
            if (dao.snapshot(snapshot.sourceId)?.generation != snapshot.generation) return@transaction emptyList()
            rowsFor(snapshot, channel, from, to)
        }
    /** Read a compatible published snapshot atomically, even while another generation imports. */
    fun readPublished(source: String, fingerprint: String, channel: String, from: Long, to: Long): List<EpgProgrammeRow> =
        transaction {
            val snapshot = dao.snapshot(source)?.takeIf { it.covers(fingerprint, from, to) }
                ?: return@transaction emptyList()
            rowsFor(snapshot, channel, from, to)
        }

    fun resolveChannel(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?): String? =
        transaction {
            verifySnapshot(snapshot)
            matchChannel(requireNotNull(dao.snapshot(snapshot.sourceId)), exact, names, manual).id
        }

    // Access only inside a database transaction; generation keys prevent stale mappings.
    private var aliasKey: Pair<String, String>? = null
    private var aliasIndex: EpgAliasIndex? = null
    // Numeric diagnostic/test hook: no alias names, IDs or provider data.
    internal fun aliasIndexReady() = transaction { aliasIndex != null }
    private var aliasOwners: Map<String, Pair<String,String>> = emptyMap()
    private fun index(snapshot: EpgSnapshot): EpgAliasIndex? {
        val key = snapshot.sourceId to snapshot.generation
        if (aliasKey == key) return aliasIndex
        val started = System.nanoTime()
        val parts = members(snapshot)
        val count = if (parts.isEmpty()) dao.aliasCount(snapshot.sourceId, snapshot.generation)
            else parts.sumOf { dao.aliasCount(it.sourceId, it.generation) }
        val chars = if (count in 1..30_000) {
            if (parts.isEmpty()) dao.aliasChars(snapshot.sourceId, snapshot.generation)
            else parts.sumOf { dao.aliasChars(it.sourceId, it.generation) }
        } else Long.MAX_VALUE
        val rows = if (count in 1..30_000 && chars <= 4_000_000L)
            if (parts.isEmpty()) dao.aliases(snapshot.sourceId, snapshot.generation)
                else dao.manifestAliases(snapshot.generation) else null
        aliasOwners = if (parts.isNotEmpty() && rows != null)
            rows.filter { it.normalized.isEmpty() }.associate { it.channelId to (it.sourceId to it.generation) }
            else emptyMap()
        aliasIndex = rows?.let(::EpgAliasIndex)
        aliasKey = key
        EpgDiagnostics.event(DiagnosticEvent.EPG_ALIAS_INDEX, DiagnosticField.ENTRIES to count.toLong(),
            DiagnosticField.SKIPPED to if (aliasIndex == null) 1L else 0L,
            DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
        return aliasIndex
    }

    private val bindings = EpgBindingCache()

    private var bindingWrites = 0
    private var lastSlowMatchNs: Long? = null
    private fun timedMatch(compute: () -> EpgMatch): EpgMatch {
        val started = System.nanoTime()
        try { return compute() }
        finally {
            val now = System.nanoTime()
            val elapsed = now - started
            val previous = lastSlowMatchNs
            if (elapsed >= 250_000_000L && (previous == null || now - previous >= 1_000_000_000L)) {
                lastSlowMatchNs = now
                EpgDiagnostics.event(DiagnosticEvent.EPG_MATCH_SLOW, DiagnosticField.ELAPSED_MS to elapsed / 1_000_000L)
            }
        }
    }
    private fun bindingInputVersion(names: List<String>, manual: String?): String =
        if (manual == null && names.isNotEmpty()) "epg.binding.input.name.v3" else "epg.binding.input.v1"

    private fun bindingInputKey(version: String, exact: String?, names: List<String>,
                                manual: String?, selection: String?): String =
        app.lunatv.core.PlaylistIdentity.digest(version,
            if (exact == null) "0" else "1", exact.orEmpty(),
            if (manual == null) "0" else "1", manual.orEmpty(),
            if (selection == null) "0" else "1", selection.orEmpty(), *names.toTypedArray())

    private fun rememberedMatch(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?,
                                scopes: Set<String>?, compute: () -> EpgMatch): EpgMatch {
        val identity = matchingIdentity(snapshot, scopes)
        val revision = identity.revision
        val selection = identity.selection
        return bindings.resolve(snapshot.sourceId, revision, exact, names, manual, selection) {
            // Hash inputs, preserving null/empty distinction and name order. No URL or
            // credentials in the persisted key. Negative results are equally reusable.
            val size = (exact?.length ?: 0).toLong() + (manual?.length ?: 0) + names.sumOf { it.length.toLong() }
            if (names.size > 8 || size > 16_384L) return@resolve timedMatch(compute)
            // Change only keys affected by the new suffix rule. Existing direct
            // and unrelated name bindings keep their persisted identity.
            val version = bindingInputVersion(names, manual)
            fun inputKey(schema: String) = bindingInputKey(schema, exact, names, manual, selection)
            val key = inputKey(version)
            dao.binding(snapshot.sourceId, revision, key)?.let { row ->
                val kind = EpgMatchKind.entries.firstOrNull { it.name == row.kind }
                if (kind != null) return@resolve EpgMatch(row.channelId, kind)
            }
            // The matching-policy revision changed name fallbacks, not exact
            // IDs. Reuse an old authoritative exact result only under the same
            // matching revision and verify that it still owns the requested ID.
            if (version == "epg.binding.input.name.v3" && exact != null) {
                val previous = dao.binding(snapshot.sourceId, revision, inputKey("epg.binding.input.v1"))
                    ?: if (names.any { GuideChannelNames.origFallbackKeys(it).isNotEmpty() })
                        dao.binding(snapshot.sourceId, revision, inputKey("epg.binding.input.orig.v2")) else null
                if (previous?.kind == "EXACT" && previous.channelId == exact &&
                    selectedLocation(snapshot, exact, scopes)?.let { dao.hasChannel(it.first, it.second, exact) } == true)
                    return@resolve EpgMatch(exact, EpgMatchKind.EXACT)
            }
            val result = timedMatch(compute)
            dao.putBinding(EpgStoredBinding(snapshot.sourceId, revision, key, result.id, result.kind.name))
            if (++bindingWrites % 256 == 1) dao.trimBindings()
            result
        }
    }

    /** The read-only preload has no alias-size gate or completion-marker dependency.
     * Only the exact current binding key is eligible; legacy and missing keys
     * remain on the ordinary lazy resolver. */
    fun bindingPreloadRevision(fingerprint: String, scopes: Set<String>?): String? = transaction {
        val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
            ?: return@transaction null
        if (scopes != null && selectedMembers(snapshot, scopes).isEmpty()) return@transaction null
        matchingRevision(snapshot, scopes)
    }

    fun preloadBindingBatch(version: String, fingerprint: String, input: GuideInput,
                            keys: List<app.lunatv.core.GuideChannelKey>): Int? =
        preloadBindingAndIconBatch(version, fingerprint, input, keys, false)?.bindings

    fun preloadBindingAndIconBatch(version: String, fingerprint: String, input: GuideInput,
                                   keys: List<app.lunatv.core.GuideChannelKey>,
                                   preloadIcons: Boolean): EpgBindingPreloadResult? = transaction {
        require(keys.size <= 50 && input.shared)
        val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
            ?: return@transaction null
        val identity = matchingIdentity(snapshot, input.selectedScopes)
        if (identity.revision != version ||
            (input.selectedScopes != null && selectedMembers(snapshot, input.selectedScopes).isEmpty()))
            return@transaction null
        val requested = keys.mapNotNull { channel ->
            val exact = input.ids[channel]
            val names = input.names[channel].orEmpty()
            val size = (exact?.length ?: 0).toLong() + names.sumOf { it.length.toLong() }
            if (names.size > 8 || size > 16_384L) null else
                bindingInputKey(bindingInputVersion(names, null), exact, names, null, identity.selection) to (exact to names)
        }.toMap()
        if (requested.isEmpty()) return@transaction EpgBindingPreloadResult(0, 0)
        var loaded = 0
        val iconIds = LinkedHashSet<String>()
        for (row in dao.savedBindings(snapshot.sourceId, version, requested.keys.toList())) {
            val (exact, names) = requested[row.inputKey] ?: continue
            val kind = EpgMatchKind.entries.firstOrNull { it.name == row.kind } ?: continue
            if (bindings.preload(snapshot.sourceId, version, exact, names, null, identity.selection,
                    EpgMatch(row.channelId, kind))) loaded++
            if (preloadIcons) row.channelId?.let(iconIds::add)
        }
        EpgBindingPreloadResult(loaded, if (preloadIcons)
            preloadPublishedIcons(snapshot, iconIds.toList(), input.selectedScopes) else 0)
    }

    /** Bulk-read bounded URL projections; never infer a conflicting selected
     * feed's ownership. Wider manifests and conflicting IDs stay lazy. */
    private fun preloadPublishedIcons(snapshot: EpgSnapshot, ids: List<String>,
                                      scopes: Set<String>?): Int {
        if (ids.isEmpty() || icons.size() >= icons.maxSize()) return 0
        val parts = if (scopes == null) members(snapshot) else selectedMembers(snapshot, scopes)
        if (parts.size > 8) return 0
        val locations = if (parts.isEmpty()) listOf(snapshot.sourceId to snapshot.generation)
            else parts.map { it.sourceId to it.generation }
        val selection = scopes?.toSet()
        val needed = ids.filter { id -> icons.get(IconKey(snapshot.sourceId, snapshot.generation, id, selection, true)) == null }
        if (needed.isEmpty()) return 0
        val candidates = locations.map { (source, generation) ->
            dao.iconRows(source, generation, needed).mapNotNull { row ->
                app.lunatv.core.ArtworkPolicy.url(row.iconUrl)?.let { row.channelId to it }
            }.toMap()
        }
        return needed.count { id ->
            val urls = candidates.mapNotNull { it[id] }
            // One distinct valid URL (or none) gives the same answer regardless
            // of schedule owner. Conflicts use the existing demand resolver.
            if (urls.distinct().size > 1) false else
                icons.putSpare(IconKey(snapshot.sourceId, snapshot.generation, id, selection, true),
                    IconValue(urls.firstOrNull()))
        }
    }

    /** A completed pass is disposable, like the bindings themselves. Its identity
     * is independent of programme publication, but includes the catalogue revision
     * and selected feed set. Missing/evicted individual entries still resolve safely. */
    private fun warmKey(source: CatalogSource, scopes: Set<String>?): String =
        app.lunatv.core.PlaylistIdentity.digest("epg.warm.pass.name.v3", source.sourceId, source.generation,
            source.entries.toString(), if (scopes == null) "all" else "selected", *scopes.orEmpty().sorted().toTypedArray())

    // Eager warming is optional. Large catalogues/alias sets must not
    // monopolize the same database used by live playback and the settings UI.
    private var warmBudget: Pair<String, Boolean>? = null
    fun allowsBackgroundBindingPass(source: CatalogSource, fingerprint: String): Boolean = transaction {
        if (source.entries > 2_000) return@transaction false
        val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
            ?: return@transaction false
        warmBudget?.takeIf { it.first == snapshot.generation }?.let { return@transaction it.second }
        val parts = members(snapshot)
        val count = if (parts.isEmpty()) dao.aliasCount(snapshot.sourceId, snapshot.generation).toLong()
            else parts.sumOf { dao.aliasCount(it.sourceId, it.generation).toLong() }
        val allowed = count <= 30_000L
        warmBudget = snapshot.generation to allowed
        allowed
    }

    fun pendingBindingPass(source: CatalogSource, fingerprint: String, scopes: Set<String>?): String? =
        transaction {
            val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
                ?: return@transaction null
            if (scopes != null && selectedMembers(snapshot, scopes).isEmpty()) return@transaction null
            val version = matchingRevision(snapshot, scopes)
            if (dao.binding(GLOBAL_EPG_SCOPE, version, warmKey(source, scopes))?.kind == "WARM_COMPLETE")
                null else version
        }

    /** Only match metadata, never read programme windows. The background
     * caller coordinates each bounded batch with the import mutex; visible
     * guide reads remain independent. Schedule-only publication leaves the pass valid. */
    fun warmBindingBatch(version: String, fingerprint: String, input: GuideInput,
                         keys: List<app.lunatv.core.GuideChannelKey>): Boolean = transaction {
        require(keys.size <= 50 && input.shared)
        val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf {
            it.fingerprint == fingerprint && matchingRevision(it, input.selectedScopes) == version
        } ?: return@transaction false
        if (input.selectedScopes != null && selectedMembers(snapshot, input.selectedScopes).isEmpty())
            return@transaction false
        keys.forEach { key ->
            selectedMatch(snapshot, input.ids[key], input.names[key].orEmpty(), null, input.selectedScopes)
        }
        true
    }

    fun completeBindingPass(source: CatalogSource, version: String, fingerprint: String,
                            scopes: Set<String>?): Boolean = transaction {
        val snapshot = dao.snapshot(GLOBAL_EPG_SCOPE)?.takeIf {
            it.fingerprint == fingerprint && matchingRevision(it, scopes) == version
        } ?: return@transaction false
        if (scopes != null && selectedMembers(snapshot, scopes).isEmpty()) return@transaction false
        dao.putBinding(EpgStoredBinding(GLOBAL_EPG_SCOPE, version, warmKey(source, scopes), null, "WARM_COMPLETE"))
        if (++bindingWrites % 256 == 1) dao.trimBindings()
        true
    }

    private fun matchChannel(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?): EpgMatch =
        rememberedMatch(snapshot, exact, names, manual, null) { computeMatch(snapshot, exact, names, manual) }

    private fun computeMatch(snapshot: EpgSnapshot, exact: String?, names: List<String>, manual: String?): EpgMatch {
        // A positive exact/manual match is authoritative. Avoid materializing all
        // alias rows and normalizing their names before displaying the first channel.
        // Negative lookups still use the existing complete matcher, including legacy
        // alias-only rows and manual/ambiguous-match semantics.
        if (aliasKey != (snapshot.sourceId to snapshot.generation) || aliasIndex == null) {
            if (manual != null && existsFor(snapshot, manual)) return EpgMatch(manual, EpgMatchKind.MANUAL)
            if (manual == null && exact != null && existsFor(snapshot, exact)) return EpgMatch(exact, EpgMatchKind.EXACT)
        }
        val index = index(snapshot)
        // Manifest import guarantees a sentinel for every stored channel. Old merged
        // snapshots may lack one, so keep their exact-ID SQL fallback.
        val complete = index != null && members(snapshot).isNotEmpty()
        fun exists(id: String) = if (complete) index!!.contains(id) else existsFor(snapshot, id)
        if (manual != null) return if (exists(manual)) EpgMatch(manual, EpgMatchKind.MANUAL)
            else EpgMatch(null, EpgMatchKind.INVALID_MANUAL)
        if (exact != null && (index?.contains(exact) == true || exists(exact))) return EpgMatch(exact, EpgMatchKind.EXACT)
        if (index != null) {
            if (exact != null) index.folded(exact)?.let { return EpgMatch(it, EpgMatchKind.FOLDED_ID) }
            val byName = index.names(names)
            if (byName.kind == EpgMatchKind.AMBIGUOUS && members(snapshot).isNotEmpty() &&
                names.map(GuideChannelNames::normalize).filter { it.isNotEmpty() }.distinct().size == 1) {
                // A unique exact name in a lower-priority source may resolve
                // duplicate IDs in the first source, but never a weaker match.
                val normalized = names.map(GuideChannelNames::normalize).filter { it.isNotEmpty() }.distinct()
                val parts = members(snapshot)
                val scopes = parts.map { it.sourceId }
                for (part in parts) {
                    val ids = dao.selectedMemberMatches(snapshot.generation, part.priority, scopes, normalized)
                    if (ids.size == 1) return EpgMatch(ids.single(), EpgMatchKind.NAME)
                }
            }
            if (byName.kind != EpgMatchKind.MISSING) return byName
            return exact?.let { index.identifier(it) } ?: byName
        }
        // SQLite NOCASE folds ASCII letters only. A numeric/opaque ID
        // without ASCII letters cannot gain any match from this full alias scan.
        // Never pick arbitrarily if more than one ID matches.
        if (exact != null && exact.any { it in 'a'..'z' || it in 'A'..'Z' }) {
            val parts = members(snapshot)
            val ids = if (parts.isEmpty()) dao.foldedIds(snapshot.sourceId, snapshot.generation, exact)
                else parts.firstNotNullOfOrNull { part -> dao.foldedIds(part.sourceId, part.generation, exact)
                    .filter { dao.owner(snapshot.generation, it)?.priority == part.priority }.takeIf { it.isNotEmpty() } }.orEmpty()
            if (ids.size == 1 && exists(ids.single())) return EpgMatch(ids.single(), EpgMatchKind.FOLDED_ID)
        }
        return matchSqlNames(snapshot, members(snapshot), names)
    }

    fun coverage(snapshot: EpgSnapshot): EpgCoverage = transaction {
        verifySnapshot(snapshot)
        if (snapshot.storedEntries != null) return@transaction EpgCoverage(snapshot.firstProgrammeMs, snapshot.lastProgrammeMs)
        val parts = members(snapshot)
        if (parts.isEmpty()) dao.coverage(snapshot.sourceId, snapshot.generation)
        else parts.map { dao.coverage(it.sourceId, it.generation) }.let { all ->
            EpgCoverage(all.mapNotNull { it.firstMs }.minOrNull(), all.mapNotNull { it.lastMs }.maxOrNull())
        }
    }
    private fun verifySnapshot(snapshot: EpgSnapshot) {
        val current = dao.snapshot(snapshot.sourceId)
        if (current == null || current.generation != snapshot.generation || current.fingerprint != snapshot.fingerprint)
            throw CatalogChanged()
    }
    fun matchingStats(snapshot: EpgSnapshot, keys: List<app.lunatv.core.GuideChannelKey>,
                      input: GuideInput, overrides: Map<String, String>, now: Long,
                      coverageMs: Long = 24 * 3600000L,
                      inspect: ((Int, EpgMatch, Boolean) -> Unit)? = null): EpgMatchingStats = transaction {
        verifySnapshot(snapshot)
        var result = EpgMatchingStats()
        val from = now - input.offsetMs
        val to = from + coverageMs
        val hitsBefore = bindings.hits
        val missesBefore = bindings.misses
        val matches = keys.map { key -> selectedMatch(snapshot, input.ids[key], input.names[key].orEmpty(),
            overrides[key.mediaId], input.selectedScopes) }
        val owners = matches.mapNotNull { it.id }.distinct().mapNotNull { id ->
            selectedLocation(snapshot, id, input.selectedScopes)?.let { it to id }
        }.groupBy({ it.first }, { it.second })
        val withProgramme = HashSet<String>()
        val manifest = members(snapshot).isNotEmpty()
        for ((owner, ids) in owners) {
            val (scope, generation) = owner
            if (manifest) withProgramme.addAll(dao.channelsWithProgramme(scope, generation, ids, from, to))
            else ids.filterTo(withProgramme) { dao.hasProgramme(scope, generation, it, from, to) }
        }
        keys.zip(matches).forEachIndexed { index, (key, match) ->
            val available = match.id != null && match.id in withProgramme
            inspect?.invoke(index, match, available)
            val rawId = input.ids[key]
            val title = input.names[key]?.lastOrNull()?.take(100)
            val example = title?.let { "$it [tvg-id: " + (rawId?.take(100) ?: "—") + "]" }
            result = result.add(match, available, rawId != null, example,
                rawId?.let { GuideChannelNames.textualId(it) != null } == true)
        }
        result = result.copy(cacheHits = bindings.hits - hitsBefore, cacheMisses = bindings.misses - missesBefore)
        result
    }
    fun channelIcon(scope: String, fingerprint: String, exact: String?, names: List<String>, manual: String?,
                    shared: Boolean, selectedScopes: Set<String>? = null): String? = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction null
        val id = (if (shared) selectedMatch(snapshot, exact, names, manual, selectedScopes).id else exact)
            ?: return@transaction null
        val key = IconKey(scope, snapshot.generation, id, selectedScopes?.toSet(), shared)
        icons.get(key)?.let { return@transaction it.url }
        val url = findChannelIcon(snapshot, id, shared, selectedScopes)
        icons.put(key, IconValue(url))
        url
    }

    private fun findChannelIcon(snapshot: EpgSnapshot, id: String, shared: Boolean,
                                selectedScopes: Set<String>?): String? {
        val owner = selectedLocation(snapshot, id, selectedScopes)
        val primary = app.lunatv.core.ArtworkPolicy.url(owner?.let {
            (source, generation) -> dao.icon(source, generation, id)
        })
        if (primary != null) return primary
        // Schedule ownership stays unchanged. An identical channel ID in another
        // allowed feed can supply a missing icon, without guessing by channel name.
        if (shared) {
            val candidates = if (selectedScopes == null) members(snapshot)
                else selectedMembers(snapshot, selectedScopes)
            for (part in candidates) {
                if (owner == (part.sourceId to part.generation)) continue
                val icon = app.lunatv.core.ArtworkPolicy.url(dao.icon(part.sourceId, part.generation, id))
                if (icon != null) return icon
            }
        }
        return null
    }
    fun searchChannels(scope: String, fingerprint: String, query: String,
                       selectedScopes: Set<String>? = null): List<EpgChannelChoice> = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.fingerprint == fingerprint } ?: return@transaction emptyList()
        val normalized = GuideChannelNames.normalize(query)
        val raw = query.trim().take(512).lowercase(java.util.Locale.ROOT)
        val parts = members(snapshot)
        if (parts.isEmpty()) {
            if (selectedScopes != null) return@transaction emptyList()
            return@transaction dao.searchNames(scope, snapshot.generation, normalized, raw)
                .map { EpgChannelChoice(it.channelId, it.name ?: it.fallback) }
        }
        val allowed = if (selectedScopes == null) parts else parts.filter { it.sourceId in selectedScopes }
        allowed.asSequence().flatMap { part ->
            dao.searchNames(part.sourceId, part.generation, normalized, raw).asSequence()
                .filter { selectedLocation(snapshot, it.channelId, selectedScopes) == (part.sourceId to part.generation) }
                .map { EpgChannelChoice(it.channelId, it.name ?: it.fallback, part.sourceId) }
        }.distinctBy { it.channelId }.take(100).toList()
    }
    fun readResolved(scope: String, fingerprint: String, exact: String?, names: List<String>, manual: String?,
                     from: Long, to: Long, selectedScopes: Set<String>? = null): List<EpgProgrammeRow> = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.covers(fingerprint, from, to) } ?: return@transaction emptyList()
        val id = selectedMatch(snapshot, exact, names, manual, selectedScopes).id ?: return@transaction emptyList()
        selectedRows(snapshot, id, from, to, selectedScopes)
    }

    /** Now/next shares the grid's normal window instead of reading 24 hours on
     * every focus/timer change. The indexed one-row fallback handles long shows
     * and gaps without loading a second large schedule. */
    fun readNowNext(scope: String, fingerprint: String, exact: String?, names: List<String>, manual: String?,
                    shared: Boolean, selectedScopes: Set<String>?, now: Long, from: Long, to: Long):
        Pair<EpgProgrammeRow?, EpgProgrammeRow?>? = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf {
            it.fingerprint == fingerprint && now >= it.startMs && now < it.endMs
        } ?: return@transaction null
        val id = (if (shared) selectedMatch(snapshot, exact, names, manual, selectedScopes).id else exact)
            ?: return@transaction null
        val owner = selectedLocation(snapshot, id, selectedScopes) ?: return@transaction null
        val start = maxOf(from, snapshot.startMs)
        val end = minOf(to, snapshot.endMs)
        if (now !in start until end) return@transaction null
        val rows = windowRows(owner.first, owner.second, id, start, end)
        val current = rows.firstOrNull { now >= it.startMs && now < it.endMs }
        val after = current?.endMs ?: now
        val limit = minOf(now + 24 * 3600000L, snapshot.endMs)
        val next = rows.firstOrNull { it.startMs >= after && it.startMs < limit }
            ?: if (after < limit) dao.nextProgramme(owner.first, owner.second, id, after, limit) else null
        if (current == null && next == null) null else current to next
    }

    /** Read a complete batch from exactly one published generation; never take import mutex. */
    fun readSchedules(scope: String, fingerprint: String, from: Long, to: Long,
                      keys: List<app.lunatv.core.GuideChannelKey>, input: GuideInput,
                      overrides: Map<String, String>): Pair<EpgSnapshot, List<app.lunatv.core.GuideSchedule>>? = transaction {
        val snapshot = dao.snapshot(scope)?.takeIf { it.covers(fingerprint, from, to) }
            ?: return@transaction null
        if (input.selectedScopes != null && members(snapshot).isEmpty()) return@transaction null
        // Resolve once using the existing ownership/priority rules, then read all
        // visible channels in one SQL query per feed rather than one query per row.
        val ids = keys.associateWith { key ->
            if (input.shared) selectedMatch(snapshot, input.ids[key], input.names[key].orEmpty(),
                overrides[key.mediaId], input.selectedScopes).id else input.ids[key]
        }
        val distinctIds = ids.values.filterNotNull().distinct()
        val locations = if (input.selectedScopes == null && members(snapshot).isNotEmpty() &&
            !(aliasKey == (snapshot.sourceId to snapshot.generation) && aliasIndex != null)) {
            // One indexed owner lookup for the complete visible page, not N
            // independent joins. First member in configured priority owns the ID.
            val result = HashMap<String, Pair<String, String>?>()
            val missing = distinctIds.filter { id ->
                val saved = owners.get(OwnerKey(snapshot.generation, id, null))
                if (saved != null) result[id] = saved.location
                saved == null
            }
            if (missing.isNotEmpty()) {
                val loaded = dao.manifestOwners(snapshot.generation, missing).distinctBy { it.channelId }
                    .associate { it.channelId to (it.sourceId to it.generation) }
                missing.forEach { id ->
                    val owner = loaded[id]
                    result[id] = owner
                    owners.put(OwnerKey(snapshot.generation, id, null), OwnerValue(owner))
                }
            }
            result
        } else distinctIds.associateWith { id -> selectedLocation(snapshot, id, input.selectedScopes) }
        val loaded = HashMap<String, List<EpgProgrammeRow>>()
        locations.entries.filter { it.value != null }.groupBy { it.value!! }.forEach { (owner, channels) ->
            // One batch per missing interval, not a second read of programmes
            // already covered by a neighbouring grid/OSD/day window.
            val plans = channels.associate { channel ->
                val key = EpgWindowCache.Key(owner.first, owner.second, channel.key, from, to)
                key to visibleWindows.plan(key)
            }
            val missing = LinkedHashMap<EpgWindowCache.Range, MutableList<EpgWindowCache.Key>>()
            val parts = HashMap<EpgWindowCache.Key, MutableList<List<EpgProgrammeRow>>>()
            for ((key, plan) in plans) {
                if (plan.missing.isEmpty()) loaded[key.channel] = plan.rows
                else {
                    parts[key] = arrayListOf(plan.rows)
                    for (range in plan.missing) missing.getOrPut(range) { ArrayList() }.add(key)
                }
            }
            for ((range, pending) in missing) pending.chunked(12).forEach { batch ->
                val limit = batch.size * 512
                val result = dao.programmeBatch(owner.first, owner.second, batch.map { it.channel }, range.from, range.to, limit + 1)
                val grouped = if (result.size <= limit) result.groupBy { it.channelId } else emptyMap()
                batch.forEach { key ->
                    val rows = if (result.size > limit) dao.programmes(owner.first, owner.second, key.channel, range.from, range.to)
                        else grouped[key.channel].orEmpty().take(512)
                    parts.getValue(key).add(rows)
                }
            }
            for ((key, rows) in parts) {
                val combined = if (rows.size == 2 && rows.first().isEmpty()) rows.last()
                    else visibleWindows.merge(key, rows)
                loaded[key.channel] = combined
                visibleWindows.put(key, combined)
            }
        }
        val schedules = keys.map { key ->
            val rows = ids[key]?.let { loaded[it] }.orEmpty()
            app.lunatv.core.GuideSchedule(key, rows.map {
                app.lunatv.core.GuideProgramme(key, it.programmeId, it.startMs + input.offsetMs,
                    it.endMs + input.offsetMs, it.title, it.description, it.catchupId)
            })
        }
        snapshot to schedules
    }

    private fun retirePublished(source: String) {
        bindings.clear()
        icons.evictAll()
        owners.evictAll()
        matchIdentities.evictAll()
        visibleWindows.clear()
        dao.snapshot(source)?.let { dao.retire(EpgRetired(source, it.generation)) }
        dao.deleteSnapshot(source)
        dao.deleteBindings(source)
        if (source == GLOBAL_EPG_SCOPE) dao.deleteMembers()
    }

    fun clear(source: String? = null) {
        transaction {
            val ids = if (source == null) dao.publishedSources() else if (source == GLOBAL_EPG_SCOPE)
                dao.publishedSources().filter { it == source || it.startsWith(EPG_FEED_SCOPE_PREFIX) } else listOf(source)
            if (source == null) failures.clear() else if (source == GLOBAL_EPG_SCOPE)
                failures.keys.removeAll { it == source || it.startsWith(EPG_FEED_SCOPE_PREFIX) } else failures.remove(source)
            ids.forEach(::retirePublished)
        }
        mutableProgress.value = null
        changed()
        requestCleanup()
    }

    /** Automatic maintenance for an empty configured global feed list.
     * Unlike explicit Clear, a no-op must not invalidate visible schedules. Caller holds mutex. */
    /** Drop only the shared manifest; keep per-feed snapshots for re-enable. */
    fun clearGlobalManifest() {
        val removed = transaction {
            if (dao.snapshot(GLOBAL_EPG_SCOPE) == null) false
            else { retirePublished(GLOBAL_EPG_SCOPE); true }
        }
        if (removed) { changed(); requestCleanup() }
    }

    fun clearUnusedGlobal() {
        val removed = transaction {
            failures.keys.removeAll { it == GLOBAL_EPG_SCOPE || it.startsWith(EPG_FEED_SCOPE_PREFIX) }
            val ids = dao.publishedSources().filter { it == GLOBAL_EPG_SCOPE || it.startsWith(EPG_FEED_SCOPE_PREFIX) }
            ids.forEach(::retirePublished)
            ids.isNotEmpty()
        }
        if (removed) {
            changed()
            requestCleanup()
        }
    }

    fun pruneFeeds(keep: Set<String>) {
        val removed = transaction {
            val ids = dao.publishedSources().filter { it.startsWith(EPG_FEED_SCOPE_PREFIX) && it !in keep }
            ids.forEach(::retirePublished)
            failures.keys.removeAll { it.startsWith(EPG_FEED_SCOPE_PREFIX) && it !in keep }
            ids.isNotEmpty()
        }
        if (removed) requestCleanup()
    }

    fun prune(keep: Set<String>) {
        val removed = transaction {
            failures.keys.removeAll { it !in keep && !it.startsWith(EPG_FEED_SCOPE_PREFIX) }
            val ids = dao.publishedSources().filterNot { it in keep || it.startsWith(EPG_FEED_SCOPE_PREFIX) }
            ids.forEach(::retirePublished)
            ids.isNotEmpty()
        }
        if (removed) requestCleanup()
    }
}
