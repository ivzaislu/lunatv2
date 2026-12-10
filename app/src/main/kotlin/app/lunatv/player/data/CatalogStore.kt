package app.lunatv.player.data

import androidx.room.*
import app.lunatv.core.SourceKind
import java.util.UUID
import java.util.concurrent.Callable
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "catalog_runs",
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"],
        childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)])
data class CatalogRunRow(
    @PrimaryKey val sourceId: String,
    val requestedGeneration: String?,
    val publishedGeneration: String?,
    val entries: Int,
    val skipped: Int,
    val unsupported: Int,
    val headerJson: String?
)

@Entity(tableName = "catalog_entries", primaryKeys = ["sourceId", "generation", "ordinal"],
    foreignKeys = [ForeignKey(entity = SourceRow::class, parentColumns = ["id"],
        childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE)])
class CatalogEntryRow(
    val sourceId: String, val generation: String, val ordinal: Int,
    val title: String, val groupName: String?, val number: String?, val tvgId: String?,
    val streamKey: String, val url: String, val logo: String?, val tvgName: String?,
    val headersJson: String, val attributesJson: String,
    val catchupType: String?, val catchupSource: String?, val catchupDays: Int?, val catchupCorrection: String?,
    val authNonce: ByteArray?, val authCiphertext: ByteArray?
) {
    fun sizeBytes(): Long = listOf(title, groupName, number, tvgId, streamKey, url, logo, tvgName,
        headersJson, attributesJson, catchupType, catchupSource).sumOf { it?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L } +
        (authNonce?.size ?: 0) + (authCiphertext?.size ?: 0)

    override fun toString() = "CatalogEntryRow(redacted)"
}

/** Validated publication and non-secret guide configuration in a single projection. */
class CatalogGuideSourceRow(val kind: String, val entries: Int, val revision: String,
                            val epgShiftMinutes: Int, val epgUrl: String, val headerJson: String?) {
    override fun toString() = "CatalogGuideSourceRow(redacted)"
}
class CatalogGuideRow(val ordinal: Int, val title: String, val tvgId: String?, val tvgName: String?)
class CatalogLogoRow(val ordinal: Int, val logo: String?)
data class CatalogLogoVersion(val sourceId: String, val generation: String, val revision: String)

class CatalogArchiveRow(val ordinal: Int, val url: String, val catchupType: String?,
    val catchupSource: String?, val catchupDays: Int?, val catchupCorrection: String?) {
    override fun toString() = "CatalogArchiveRow(redacted)"
}

data class CatalogLogoCounts(val total: Int, val withUrl: Int)

data class CatalogGroupCount(val groupName: String?, val count: Int, val firstOrdinal: Int)
class CatalogSeedRow(val ordinal: Int, val title: String, val groupName: String?, val number: String?,
    val tvgId: String?, val streamKey: String)

data class CatalogSummary(val sourceId: String, val entries: Int, val skipped: Int, val unsupported: Int,
                          val partial: Boolean = false)

@Dao
interface CatalogDao {
    @Query("""SELECT s.id AS sourceId, s.name, r.publishedGeneration AS generation, r.entries
        FROM sources s JOIN catalog_runs r ON r.sourceId = s.id
        WHERE s.enabled = 1 AND s.loadLive = 1 AND s.kind IN ('M3U', 'XTREAM', 'STALKER')
        AND r.publishedGeneration IS NOT NULL AND r.entries > 0
        ORDER BY s.name COLLATE NOCASE, s.id""")
    fun available(): Flow<List<CatalogSource>>
    // One shared lightweight observer, not a connection/credential read per row.
    @Query("""SELECT s.id AS sourceId,r.publishedGeneration AS generation,c.revision
        FROM sources s JOIN catalog_runs r ON r.sourceId=s.id JOIN connections c ON c.sourceId=s.id
        WHERE s.enabled=1 AND s.loadLive=1 AND s.kind IN ('M3U','XTREAM','STALKER')
        AND r.publishedGeneration IS NOT NULL AND r.entries BETWEEN 1 AND 100000""")
    fun logoVersions(): Flow<List<CatalogLogoVersion>>
    @Query("""SELECT EXISTS(SELECT 1 FROM sources s JOIN catalog_runs r ON r.sourceId=s.id
        JOIN connections c ON c.sourceId=s.id
        WHERE s.id=:id AND s.enabled=1 AND s.loadLive=1 AND s.kind IN ('M3U','XTREAM','STALKER')
        AND r.publishedGeneration=:generation AND r.entries BETWEEN 1 AND 100000
        AND :ordinal>=0 AND :ordinal<r.entries AND c.revision=:revision)""")
    fun logoVersionValid(id: String, generation: String, ordinal: Int, revision: String): Boolean
    @Query("""SELECT e.* FROM catalog_entries e JOIN catalog_runs r ON r.sourceId = e.sourceId
        AND r.publishedGeneration = e.generation
        WHERE e.sourceId = :id AND e.generation = :generation AND e.ordinal = :ordinal""")
    fun publishedEntry(id: String, generation: String, ordinal: Int): CatalogEntryRow?
    @Query("SELECT ordinal, logo FROM catalog_entries WHERE sourceId = :id AND generation = :generation AND ordinal = :ordinal")
    fun logoEntry(id: String, generation: String, ordinal: Int): CatalogLogoRow?
    @Query("SELECT ordinal, logo FROM catalog_entries WHERE sourceId = :id AND generation = :generation AND ordinal IN (:ordinals)")
    fun logoEntries(id: String, generation: String, ordinals: List<Int>): List<CatalogLogoRow>
    @Query("SELECT ordinal,title,tvgId,tvgName FROM catalog_entries WHERE sourceId = :id AND generation = :generation AND ordinal IN (:ordinals)")
    fun guideEntries(id: String, generation: String, ordinals: List<Int>): List<CatalogGuideRow>
    @Query("SELECT attributesJson FROM catalog_entries WHERE sourceId=:id AND generation=:generation AND ordinal=:ordinal")
    fun nativeAttributes(id: String, generation: String, ordinal: Int): String?
    @Query("""SELECT s.kind,r.entries,c.revision,c.epgShiftMinutes,c.epgUrl,r.headerJson
        FROM sources s JOIN catalog_runs r ON r.sourceId=s.id JOIN connections c ON c.sourceId=s.id
        WHERE s.id=:id AND s.enabled=1 AND s.loadLive=1 AND s.kind IN ('M3U','XTREAM','STALKER')
        AND r.publishedGeneration=:generation AND r.entries BETWEEN 1 AND 100000""")
    fun guideSource(id: String, generation: String): CatalogGuideSourceRow?
    @Query("SELECT ordinal,url,catchupType,catchupSource,catchupDays,catchupCorrection FROM catalog_entries WHERE sourceId = :id AND generation = :generation AND ordinal IN (:ordinals)")
    fun archiveEntries(id: String, generation: String, ordinals: List<Int>): List<CatalogArchiveRow>
    @Query("SELECT DISTINCT tvgId FROM catalog_entries WHERE sourceId = :id AND generation = :generation AND tvgId IS NOT NULL")
    fun guideIds(id: String, generation: String): List<String>
    @Query("""SELECT e.groupName, COUNT(*) AS count, MIN(e.ordinal) AS firstOrdinal
        FROM catalog_entries e JOIN catalog_runs r ON r.sourceId = e.sourceId AND r.publishedGeneration = e.generation
        WHERE e.sourceId = :id GROUP BY e.groupName ORDER BY firstOrdinal""")
    fun groups(id: String): Flow<List<CatalogGroupCount>>
    @Query("""SELECT COUNT(*) AS total,
        COALESCE(SUM(CASE WHEN e.logo IS NOT NULL AND TRIM(e.logo) != '' THEN 1 ELSE 0 END), 0) AS withUrl
        FROM catalog_entries e JOIN catalog_runs r ON r.sourceId = e.sourceId AND r.publishedGeneration = e.generation
        WHERE e.sourceId = :id""")
    fun logoCounts(id: String): CatalogLogoCounts
    @Query("SELECT * FROM sources WHERE id = :id") fun source(id: String): SourceRow?
    @Query("SELECT * FROM connections WHERE sourceId = :id") fun connection(id: String): ConnectionRow?
    @Query("SELECT * FROM catalog_runs WHERE sourceId = :id") fun run(id: String): CatalogRunRow?
    @Insert(onConflict = OnConflictStrategy.ABORT) fun insertRun(row: CatalogRunRow)
    @Update fun updateRun(row: CatalogRunRow): Int
    @Insert(onConflict = OnConflictStrategy.ABORT) fun insertEntries(rows: List<CatalogEntryRow>)
    @Query("DELETE FROM catalog_entries WHERE sourceId = :id AND generation != :keep")
    fun deleteOtherEntries(id: String, keep: String)
    @Query("DELETE FROM catalog_entries WHERE sourceId = :id") fun deleteEntries(id: String)
    @Query("DELETE FROM catalog_runs WHERE sourceId = :id") fun deleteRun(id: String)
    @Query("""DELETE FROM catalog_entries WHERE sourceId = :id AND generation = :generation
        AND NOT EXISTS (SELECT 1 FROM catalog_runs WHERE sourceId = :id AND publishedGeneration = :generation)""")
    fun discardEntries(id: String, generation: String)
    @Query("""SELECT sourceId, entries, skipped, unsupported,
        CASE WHEN headerJson LIKE '{"stalkerPartial":true,%' THEN 1 ELSE 0 END AS partial FROM catalog_runs
        WHERE publishedGeneration IS NOT NULL ORDER BY sourceId""")
    fun summaries(): Flow<List<CatalogSummary>>
    @Query("""SELECT sourceId, entries, skipped, unsupported,
        CASE WHEN headerJson LIKE '{"stalkerPartial":true,%' THEN 1 ELSE 0 END AS partial FROM catalog_runs
        WHERE sourceId = :id AND publishedGeneration IS NOT NULL""")
    fun summary(id: String): CatalogSummary?
    @Query("""SELECT e.* FROM catalog_entries e JOIN catalog_runs r ON r.sourceId = e.sourceId
        AND r.publishedGeneration = e.generation WHERE e.sourceId = :id
        ORDER BY e.ordinal LIMIT :limit OFFSET :offset""")
    fun publishedPage(id: String, offset: Int, limit: Int): List<CatalogEntryRow>
    @Query("""SELECT * FROM catalog_entries WHERE sourceId = :id AND generation = :generation
        AND ordinal >= :start ORDER BY ordinal LIMIT :limit""")
    fun generationPage(id: String, generation: String, start: Int, limit: Int): List<CatalogEntryRow>
    @Query("""SELECT ordinal, title, groupName, number, tvgId, streamKey FROM catalog_entries
        WHERE sourceId = :id AND generation = :generation AND ordinal >= :start ORDER BY ordinal LIMIT :limit""")
    fun seedPage(id: String, generation: String, start: Int, limit: Int): List<CatalogSeedRow>
}

internal class StaleCatalogImport : IllegalStateException("Catalog import superseded")
internal class CatalogStorageFailure : IllegalStateException("Catalog storage failed")
internal class CatalogImportLimit : IllegalStateException("Catalog import size limit")

internal class CatalogTicket(val source: SourceRow, val connection: ConnectionRow, val generation: String) {
    internal var nextOrdinal = 0
    internal var bytes = 0L
    override fun toString() = "CatalogTicket(redacted)"
}

/** Blocking Room work, IO only. Staged entries are never returned by publishedPage. */
internal class CatalogStore(private val db: LunaDatabase) {
    private val dao = db.catalog()
    val summaries = dao.summaries()
    private fun <T> transaction(action: () -> T): T = db.runInTransaction(Callable { action() })

    fun begin(id: String, kind: SourceKind = SourceKind.M3U): CatalogTicket = transaction {
        val source = dao.source(id) ?: throw StaleCatalogImport()
        if (source.kind != kind.name || (kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && !source.loadLive) ||
            (kind == SourceKind.STALKER && !source.enabled)) throw StaleCatalogImport()
        val connection = dao.connection(id) ?: throw CatalogStorageFailure()
        val generation = UUID.randomUUID().toString()
        val old = dao.run(id)
        // Recover abandoned staging from a crash or an older operation, keeping the visible snapshot.
        if (old?.publishedGeneration == null) dao.deleteEntries(id)
        else dao.deleteOtherEntries(id, old.publishedGeneration)
        if (old == null) dao.insertRun(CatalogRunRow(id, generation, null, 0, 0, 0, null))
        else check(dao.updateRun(old.copy(requestedGeneration = generation)) == 1)
        CatalogTicket(source, connection, generation)
    }

    private fun current(ticket: CatalogTicket): CatalogRunRow {
        val id = ticket.source.id
        val run = dao.run(id) ?: throw StaleCatalogImport()
        val connection = dao.connection(id) ?: throw StaleCatalogImport()
        if (run.requestedGeneration != ticket.generation || dao.source(id) != ticket.source ||
            connection.revision != ticket.connection.revision) throw StaleCatalogImport()
        return run
    }

    fun append(ticket: CatalogTicket, rows: List<CatalogEntryRow>) {
        require(rows.isNotEmpty() && rows.size <= 500)
        val sizes = rows.map { it.sizeBytes() }
        val bytes = sizes.sum()
        if (ticket.nextOrdinal + rows.size > 100_000 || ticket.bytes + bytes > 128L * 1024 * 1024 ||
            sizes.any { it > 256 * 1024 }) throw CatalogImportLimit()
        require(rows.withIndex().all { (i, row) -> row.sourceId == ticket.source.id &&
            row.generation == ticket.generation && row.ordinal == ticket.nextOrdinal + i })
        transaction { current(ticket); dao.insertEntries(rows) }
        ticket.nextOrdinal += rows.size
        ticket.bytes += bytes
    }

    fun publish(ticket: CatalogTicket, entries: Int, skipped: Int, unsupported: Int,
                header: String? = null, checkCanceled: () -> Unit = {}): CatalogSummary = transaction {
        require(entries > 0 && entries == ticket.nextOrdinal && skipped >= 0 && unsupported in 0..skipped)
        val run = current(ticket)
        checkCanceled()
        check(dao.updateRun(run.copy(requestedGeneration = null, publishedGeneration = ticket.generation,
            entries = entries, skipped = skipped, unsupported = unsupported,
            headerJson = header)) == 1)
        dao.deleteOtherEntries(ticket.source.id, ticket.generation)
        checkCanceled() // Failure rolls back both pointer switch and deletion of the previous snapshot.
        CatalogSummary(ticket.source.id, entries, skipped, unsupported,
            header?.startsWith("{\"stalkerPartial\":true,") == true)
    }

    /** Partial portal response: publish only verified new rows and carry every
     * unseen old channel forward. Old published generation stays visible until
     * the merge succeeds; no missing channel is deleted on an incomplete scan.
     * Only stable keys are held in memory; old rows are read in bounded pages. */
    fun publishPartialStalker(ticket: CatalogTicket, failedPage: Int, reason: app.lunatv.core.ProviderFailure,
                              checkCanceled: () -> Unit = {}): CatalogSummary {
        require(ticket.source.kind == SourceKind.STALKER.name && ticket.nextOrdinal > 0 && failedPage > 0)
        val run = transaction { current(ticket) }
        val received = ticket.nextOrdinal
        val keys = HashSet<String>()
        var start = 0
        while (start < received) {
            checkCanceled()
            val rows = transaction {
                current(ticket)
                dao.seedPage(ticket.source.id, ticket.generation, start, minOf(1000, received - start))
            }
            check(rows.size == minOf(1000, received - start))
            rows.forEach { check(keys.add(it.streamKey)) }
            start += rows.size
        }
        val previous = run.publishedGeneration
        if (previous != null) {
            start = 0
            while (start < run.entries) {
                checkCanceled()
                val rows = transaction {
                    current(ticket)
                    dao.generationPage(ticket.source.id, previous, start, minOf(250, run.entries - start))
                }
                check(rows.size == minOf(250, run.entries - start))
                val additions = ArrayList<CatalogEntryRow>()
                for (row in rows) if (keys.add(row.streamKey)) {
                    additions.add(CatalogEntryRow(row.sourceId, ticket.generation,
                        ticket.nextOrdinal + additions.size, row.title, row.groupName, row.number,
                        row.tvgId, row.streamKey, row.url, row.logo, row.tvgName, row.headersJson,
                        row.attributesJson, row.catchupType, row.catchupSource, row.catchupDays,
                        row.catchupCorrection, row.authNonce, row.authCiphertext))
                }
                if (additions.isNotEmpty()) append(ticket, additions)
                start += rows.size
            }
        }
        val header = org.json.JSONObject().put("stalkerPartial", true)
            .put("failedPage", failedPage).put("reason", reason.name)
            .put("verifiedEntries", received).toString()
        return publish(ticket, ticket.nextOrdinal, 0, 0, header, checkCanceled)
    }

    fun discard(ticket: CatalogTicket) = transaction {
        dao.discardEntries(ticket.source.id, ticket.generation)
        dao.run(ticket.source.id)?.let {
            if (it.requestedGeneration == ticket.generation)
                dao.updateRun(it.copy(requestedGeneration = null))
        }
    }

    /** Caller must already be in the source-edit transaction. */
    fun invalidate(id: String) { dao.deleteEntries(id); dao.deleteRun(id) }
}
