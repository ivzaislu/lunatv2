package app.lunatv.player.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.lunatv.core.MediaKind
import app.lunatv.core.VodCategory
import app.lunatv.core.VodCategorySummary
import app.lunatv.core.SourceKind
import app.lunatv.core.VPORTAL_CATEGORY_CLASSIFICATION_KEY
import app.lunatv.core.VPORTAL_CATEGORY_CLASSIFICATION_VERSION
import org.json.JSONArray
import org.json.JSONObject

/** Disposable SQLite cache, deliberately separate from credentials/library Room DB.
 * Only category IDs/names and reported endpoint counts; no titles, locators or URLs. */
internal class VodCategoryStore(context: Context, name: String? = "luna-vod-summary.db") :
    SQLiteOpenHelper(context.applicationContext, name, null, 1) {
    data class Entry(val summary: VodCategorySummary?, val updatedAt: Long, val attemptAt: Long)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE summaries (
            source_id TEXT NOT NULL, kind TEXT NOT NULL, revision TEXT NOT NULL,
            payload TEXT, updated_at INTEGER NOT NULL, accessed_at INTEGER NOT NULL,
            attempt_at INTEGER NOT NULL, PRIMARY KEY(source_id, kind))""")
        db.execSQL("CREATE INDEX summary_access ON summaries(accessed_at)")
        db.execSQL("CREATE TABLE cache_state (id INTEGER PRIMARY KEY, cleaned_at INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS summaries")
        db.execSQL("DROP TABLE IF EXISTS cache_state")
        onCreate(db)
    }

    private fun args(source: MovieSource, kind: MediaKind) = arrayOf(source.id, kind.name, source.revision)
    private fun read(db: SQLiteDatabase, source: MovieSource, kind: MediaKind): Entry? =
        db.query("summaries", arrayOf("payload", "updated_at", "attempt_at"), EXACT,
            args(source, kind), null, null, null).use {
            if (!it.moveToFirst()) null else Entry(
                if (it.isNull(0)) null else decode(it.getString(0)), it.getLong(1), it.getLong(2))
        }

    private fun obsoleteVPortal(source: MovieSource, entry: Entry?): Boolean =
        source.kind == SourceKind.VPORTAL.name && entry?.summary != null &&
            entry.summary.endpointCounts[VPORTAL_CATEGORY_CLASSIFICATION_KEY] != VPORTAL_CATEGORY_CLASSIFICATION_VERSION

    fun read(source: MovieSource, kind: MediaKind): Entry? =
        read(readableDatabase, source, kind).let { if (obsoleteVPortal(source, it)) Entry(null, 0L, 0L) else it }

    /** Only actual screen access touches accessed_at. A changed connection revision
     * replaces the old row; a stale refresh can no longer update it. */
    fun access(source: MovieSource, kind: MediaKind, now: Long): Entry {
        require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = read(db, source, kind)
            if (existing == null) {
                db.insertWithOnConflict("summaries", null, ContentValues().apply {
                    put("source_id", source.id); put("kind", kind.name); put("revision", source.revision)
                    putNull("payload"); put("updated_at", 0L); put("accessed_at", now); put("attempt_at", 0L)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            } else db.update("summaries", ContentValues().apply {
                put("accessed_at", now)
                if (obsoleteVPortal(source, existing)) {
                    putNull("payload"); put("updated_at", 0L); put("attempt_at", 0L)
                }
            }, EXACT, args(source, kind))
            db.setTransactionSuccessful()
            return if (obsoleteVPortal(source, existing)) Entry(null, 0L, 0L)
                else existing ?: Entry(null, 0L, 0L)
        } finally { db.endTransaction() }
    }

    fun attempted(source: MovieSource, kind: MediaKind, now: Long) {
        writableDatabase.update("summaries", ContentValues().apply { put("attempt_at", now) },
            EXACT, args(source, kind))
    }

    /** Do not rewrite an unchanged payload; successful timestamp still advances.
     * An obsolete/inactive row is not recreated by background work. */
    fun write(source: MovieSource, kind: MediaKind, summary: VodCategorySummary, now: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = read(db, source, kind) ?: return false
            val count = db.update("summaries", ContentValues().apply {
                if (existing.summary != summary) put("payload", encode(summary))
                put("updated_at", now)
            }, EXACT, args(source, kind))
            db.setTransactionSuccessful()
            return count == 1
        } finally { db.endTransaction() }
    }

    /** The two VPortal summaries describe the same root probe. Keep them
     * atomic, with the same revision and timestamp; do not resurrect old rows. */
    fun writeVPortal(source: MovieSource, kinds: Set<MediaKind>,
                     both: app.lunatv.core.VPortalCategorySummaries, now: Long): Boolean {
        require(kinds.isNotEmpty() && kinds.all { it == MediaKind.MOVIE || it == MediaKind.SERIES })
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (kind in kinds) {
                val existing = read(db, source, kind) ?: return false
                val summary = if (kind == MediaKind.MOVIE) both.combined else both.series
                if (db.update("summaries", ContentValues().apply {
                        if (existing.summary != summary) put("payload", encode(summary))
                        put("updated_at", now)
                    }, EXACT, args(source, kind)) != 1) return false
            }
            db.setTransactionSuccessful()
            return true
        } finally { db.endTransaction() }
    }

    /** Persist the daily cleanup checkpoint across process restarts.
     * Successful background refresh must never extend the inactivity lifetime. */
    fun pruneIfDue(now: Long): Int {
        fun due(db: SQLiteDatabase): Boolean {
            val last = db.rawQuery("SELECT cleaned_at FROM cache_state WHERE id=1", null).use {
                if (it.moveToFirst()) it.getLong(0) else null
            }
            return last == null || now - last !in 0L until DAY
        }
        // A frequent process restart must not take a write transaction just
        // to discover that the persisted daily checkpoint is still fresh.
        if (!due(readableDatabase)) return 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (!due(db)) {
                db.setTransactionSuccessful()
                return 0
            }
            val removed = db.delete("summaries", "accessed_at <= ?", arrayOf((now - RETENTION).toString()))
            db.insertWithOnConflict("cache_state", null, ContentValues().apply {
                put("id", 1); put("cleaned_at", now)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            return removed
        } finally { db.endTransaction() }
    }

    fun pruneSources(keep: Set<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val ids = db.rawQuery("SELECT DISTINCT source_id FROM summaries", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            for (id in ids) if (id !in keep) db.delete("summaries", "source_id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object {
        const val DAY = 86_400_000L
        const val RETENTION = 30 * DAY
        const val RETRY = 5 * 60_000L
        private const val EXACT = "source_id = ? AND kind = ? AND revision = ?"
        // Keep a single TEXT row safely below a typical Android CursorWindow limit.
        private const val MAX_PAYLOAD = 1_000_000

        private fun encode(summary: VodCategorySummary): String {
            val rows = JSONArray()
            for (category in summary.categories) rows.put(JSONObject().put("id", category.id)
                .put("title", category.title).put("parent", category.parentId ?: JSONObject.NULL)
                .apply { category.reportedCount?.let { put("count", it) } })
            val counts = JSONObject()
            for ((endpoint, count) in summary.endpointCounts) counts.put(endpoint, count ?: JSONObject.NULL)
            return JSONObject().put("categories", rows).put("counts", counts).toString()
                .also { require(it.length <= MAX_PAYLOAD && it.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD) }
        }

        private fun decode(payload: String): VodCategorySummary? = try {
            require(payload.length <= MAX_PAYLOAD)
            val root = JSONObject(payload)
            val rows = root.getJSONArray("categories")
            require(rows.length() <= 4_000)
            val categories = (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                VodCategory(row.getString("id"), row.getString("title"),
                    if (row.isNull("parent")) null else row.getString("parent"),
                    if (row.isNull("count")) null else row.getLong("count"))
            }
            val counts = root.getJSONObject("counts")
            require(counts.length() <= 8)
            VodCategorySummary(categories, counts.keys().asSequence().associateWith {
                if (counts.isNull(it)) null else counts.getLong(it)
            })
        } catch (_: Exception) { null }
    }
}
