package app.lunatv.player.data

import androidx.room.withTransaction
import app.lunatv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SourceRepository internal constructor(private val db: LunaDatabase, private val cipher: ConnectionCipher) {
    private val dao = db.sources()
    val sources: Flow<List<Source>> = dao.observe().map { rows -> rows.map(SourceRow::model) }

    /** Metadata and encrypted payload are inserted in one database transaction. */
    suspend fun add(name: String, kind: SourceKind, connection: Connection): Source = withContext(Dispatchers.IO) {
        val source = Source.create(name, kind)
        val validated = SourceInput.validate(kind, connection)
        val encrypted = cipher.seal(source.id, validated)
        db.withTransaction {
            dao.insert(SourceRow.from(source))
            dao.insertConnection(encrypted)
        }
        source
    }
    suspend fun open(id: String): Pair<Source, Connection>? = withContext(Dispatchers.IO) {
        val pair = db.withTransaction {
            val source = dao.get(id) ?: return@withTransaction null
            val row = checkNotNull(dao.connection(id)) { "Connection missing" }
            source.model() to row
        } ?: return@withContext null
        pair.first to cipher.open(pair.second)
    }
    suspend fun setEnabled(id: String, enabled: Boolean) { dao.setEnabled(id, enabled) }
    suspend fun delete(id: String) { dao.delete(id) }
}
