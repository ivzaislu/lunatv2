package app.lunatv.player.data

import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

/** Logical SQLite page accounting, separate from actual main/WAL file sizes.
 * Non-free pages include indexes and internal slack, not just programme data. */
internal data class EpgDiskSnapshot(
    val pageSize: Long, val pages: Long, val freePages: Long,
    val fileBytes: Long, val walBytes: Long, val availableBytes: Long,
    val knownEntries: Long, val snapshots: Long, val unknownCounts: Long,
    val retired: Long, val autoVacuum: Long
) {
    val freeBytes get() = freePages * pageSize
    val occupiedBytes get() = (pages - freePages) * pageSize
    val freePercent get() = if (pages == 0L) 0L else freePages * 100L / pages
}

/** Read-only, header PRAGMAs and small metadata tables. No COUNT on programmes,
 * no transaction that takes a writer lock. Skip a moving page-count sample. */
internal fun readEpgDiskSnapshot(db: SupportSQLiteDatabase, file: File): EpgDiskSnapshot? {
    fun scalar(sql: String): Long = db.query(sql).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getLong(0)
    }
    val pageSize = scalar("PRAGMA page_size")
    val pages = scalar("PRAGMA page_count")
    val free = scalar("PRAGMA freelist_count")
    val vacuum = scalar("PRAGMA auto_vacuum")
    // Manifest counts duplicate their physical feed snapshots; exclude the
    // manifest itself. Legacy null counts remain unknown, never scan programmes.
    val counts = db.query("""SELECT COUNT(*), COALESCE(SUM(s.storedEntries),0),
        COUNT(*) - COUNT(s.storedEntries) FROM epg_snapshots s
        WHERE NOT EXISTS (SELECT 1 FROM epg_members m WHERE m.manifest = s.generation)""").use { cursor ->
        check(cursor.moveToFirst())
        Triple(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))
    }
    val retired = scalar("SELECT COUNT(*) FROM epg_retired")
    if (pageSize <= 0 || pages < 0 || free !in 0L..pages || scalar("PRAGMA page_count") != pages ||
        scalar("PRAGMA freelist_count") != free) return null
    return EpgDiskSnapshot(pageSize, pages, free, file.length(), File(file.path + "-wal").length(),
        file.parentFile?.usableSpace ?: 0L, counts.second, counts.first, counts.third, retired, vacuum)
}
