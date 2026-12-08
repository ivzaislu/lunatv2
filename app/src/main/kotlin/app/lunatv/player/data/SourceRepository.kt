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

    internal val movieSources = dao.movieSources()
    internal val seriesSources = dao.seriesSources()

    internal suspend fun openMovieSource(expected: MovieSource): Connection = withContext(Dispatchers.IO) {
        val row = db.withTransaction {
            if (dao.movieSource(expected.id) != expected) throw ProviderException(ProviderFailure.UNSUPPORTED)
            dao.connection(expected.id) ?: throw ProviderException(ProviderFailure.STORAGE)
        }
        cipher.open(row)
    }

    internal suspend fun checkMovieSource(expected: MovieSource) {
        if (dao.movieSource(expected.id) != expected) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    internal suspend fun openSeriesSource(expected: MovieSource): Connection = withContext(Dispatchers.IO) {
        val row = db.withTransaction {
            if (dao.seriesSource(expected.id) != expected) throw ProviderException(ProviderFailure.UNSUPPORTED)
            dao.connection(expected.id) ?: throw ProviderException(ProviderFailure.STORAGE)
        }
        cipher.open(row)
    }

    internal suspend fun checkSeriesSource(expected: MovieSource) {
        if (dao.seriesSource(expected.id) != expected) throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

    /** Metadata and encrypted payload are inserted in one database transaction. */
    suspend fun add(name: String, kind: SourceKind, connection: Connection,
                    live: Boolean = kind != SourceKind.VPORTAL, movies: Boolean = true, series: Boolean = true): Source = withContext(Dispatchers.IO) {
        val source = SourceInput.selection(Source.create(name, kind), live, movies, series)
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
    suspend fun edit(id: String, kind: SourceKind, name: String, connection: Connection,
                     live: Boolean, movies: Boolean, series: Boolean) = withContext(Dispatchers.IO) {
        val validated = SourceInput.validate(kind, connection)
        val label = SourceInput.name(name)
        val encrypted = cipher.seal(id, validated)
        db.withTransaction {
            val current = checkNotNull(dao.get(id)) { "Source missing" }.model()
            require(current.kind == kind)
            val updated = SourceInput.selection(current.copy(name = label), live, movies, series)
            check(dao.update(SourceRow.from(updated)) == 1)
            check(dao.updateConnection(encrypted) == 1)
            CatalogStore(db).invalidate(id)
        }
    }
    suspend fun setEnabled(id: String, enabled: Boolean) { dao.setEnabled(id, enabled) }
    suspend fun delete(id: String) { dao.delete(id) }
}
