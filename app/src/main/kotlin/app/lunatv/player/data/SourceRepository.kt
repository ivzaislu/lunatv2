package app.lunatv.player.data

import androidx.room.withTransaction
import app.lunatv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SourceRepository internal constructor(private val db: LunaDatabase, private val cipher: ConnectionCipher) {
    private val dao = db.sources()
    private val stalkerLock = Mutex()
    private val stalkerSessions = LinkedHashMap<String, StalkerApi>(4, .75f, true)
    private data class XtreamSession(val revision: String, val api: XtreamApi)
    private val xtreamSessions = LinkedHashMap<String, XtreamSession>(4, .75f, true)
    internal val xtreamVodSnapshots = XtreamVodSnapshotCache()
    private data class VPortalSession(val revision: String, val api: VPortalApi)
    private val vportalSessions = LinkedHashMap<String, VPortalSession>(4, .75f, true)

    internal suspend fun vportalVodSession(expected: MovieSource, kind: MediaKind): VPortalApi =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
                if (expected.kind != SourceKind.VPORTAL.name || dao.vportalSummarySource(expected.id, kind == MediaKind.MOVIE) != expected)
                    throw ProviderException(ProviderFailure.UNSUPPORTED)
                vportalSessions[expected.id]?.takeIf { it.revision == expected.revision }?.let { return@withLock it.api }
                val row = dao.connection(expected.id) ?: throw ProviderException(ProviderFailure.STORAGE)
                if (row.revision != expected.revision) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val api = VPortalApi(cipher.open(row))
                vportalSessions.put(expected.id, VPortalSession(expected.revision, api))?.api?.close()
                while (vportalSessions.size > 4) vportalSessions.remove(vportalSessions.keys.first())?.api?.close()
                api
            }
        }

    /** Shared, revision-scoped client for movie/series browse, details and resolve.
     * Hold the mutation lock only during validation/acquisition, never during HTTP. */
    internal suspend fun xtreamVodSession(expected: MovieSource, kind: MediaKind): XtreamApi =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                require(kind == MediaKind.MOVIE || kind == MediaKind.SERIES)
                val actual = if (kind == MediaKind.MOVIE) dao.movieSource(expected.id) else dao.seriesSource(expected.id)
                if (expected.kind != SourceKind.XTREAM.name || actual != expected)
                    throw ProviderException(ProviderFailure.UNSUPPORTED)
                xtreamSessions[expected.id]?.takeIf { it.revision == expected.revision }?.let {
                    return@withLock it.api
                }
                val row = dao.connection(expected.id) ?: throw ProviderException(ProviderFailure.STORAGE)
                if (row.revision != expected.revision) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val api = XtreamApi(cipher.open(row))
                xtreamSessions[expected.id] = XtreamSession(expected.revision, api)
                while (xtreamSessions.size > 4) xtreamSessions.remove(xtreamSessions.keys.first())
                api
            }
        }

    /** Source mutations use the same lock as session acquisition. A client is
     * opened once, not once per portal page; eviction/edit closes its calls. */
    internal suspend fun stalkerSession(id: String): StalkerApi = withContext(Dispatchers.IO) {
        stalkerLock.withLock {
            val source = dao.get(id)?.model() ?: throw ProviderException(ProviderFailure.STORAGE)
            if (source.kind != SourceKind.STALKER || !source.enabled)
                throw ProviderException(ProviderFailure.UNSUPPORTED)
            stalkerClientLocked(id)
        }
    }

    private suspend fun stalkerClientLocked(id: String): StalkerApi {
        stalkerSessions[id]?.let { return it }
        val row = dao.connection(id) ?: throw ProviderException(ProviderFailure.STORAGE)
        val api = StalkerApi(cipher.open(row))
        stalkerSessions[id] = api
        while (stalkerSessions.size > 4) {
            stalkerSessions.remove(stalkerSessions.keys.first())?.close()
        }
        return api
    }

    internal suspend fun stalkerMovieSession(expected: MovieSource): StalkerApi =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                if (expected.kind != SourceKind.STALKER.name || dao.movieSource(expected.id) != expected)
                    throw ProviderException(ProviderFailure.UNSUPPORTED)
                stalkerClientLocked(expected.id)
            }
        }

    internal suspend fun stalkerSeriesSession(expected: MovieSource): StalkerApi =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                if (expected.kind != SourceKind.STALKER.name || dao.seriesSource(expected.id) != expected)
                    throw ProviderException(ProviderFailure.UNSUPPORTED)
                stalkerClientLocked(expected.id)
            }
        }

    val sources: Flow<List<Source>> = dao.observe().map { rows -> rows.map(SourceRow::model) }
    // Includes disabled sources: disabling does not delete their cached data.
    internal val sourceIds: Flow<Set<String>> = dao.observeIds()
        .map { it.toSet() }.distinctUntilChanged()

    /** Settings only read aggregated group metadata, not URLs or a full channel index. */
    internal fun liveGroups(id: String): Flow<List<PlaylistGroup>> = db.catalog().groups(id).map { rows ->
        val counts = linkedMapOf<String, Int>()
        for (row in rows) {
            val name = row.groupName?.trim().orEmpty()
            counts[name] = (counts[name] ?: 0) + row.count
        }
        counts.map { (name, count) -> PlaylistGroup(PlaylistIdentity.digest("group.v1", id, name), name, count) }
    }

    /** Renaming alone does not invalidate a successfully imported catalogue. */
    internal suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        val label = SourceInput.name(name)
        stalkerLock.withLock {
            db.withTransaction {
                val row = dao.get(id) ?: throw ProviderException(ProviderFailure.STORAGE)
                check(dao.update(row.copy(name = label)) == 1)
            }
        }
    }

    internal val summarySources = dao.summarySources()
    internal suspend fun vportalSummarySource(id: String, kind: MediaKind): MovieSource =
        dao.vportalSummarySource(id, kind == MediaKind.MOVIE) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)

    internal suspend fun checkVodSummarySource(expected: MovieSource, kind: MediaKind) {
        if (expected.kind == SourceKind.VPORTAL.name) {
            if (vportalSummarySource(expected.id, kind) != expected) throw ProviderException(ProviderFailure.UNSUPPORTED)
        } else if (kind == MediaKind.SERIES) checkSeriesSource(expected)
        else checkMovieSource(expected)
    }
    internal val movieSources = dao.movieSources()
    internal val seriesSources = dao.seriesSources()
    internal val vportalSources = dao.vportalSources()

    internal suspend fun openMovieSource(expected: MovieSource): Connection = withContext(Dispatchers.IO) {
        if (expected.kind != SourceKind.XTREAM.name) throw ProviderException(ProviderFailure.UNSUPPORTED)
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
        if (expected.kind != SourceKind.XTREAM.name) throw ProviderException(ProviderFailure.UNSUPPORTED)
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
                     live: Boolean, movies: Boolean, series: Boolean): Unit =
        patch(id, forceRevision = true) { current, _ ->
            require(current.kind == kind)
            SourceInput.selection(current.copy(name = name), live, movies, series) to connection
        }

    /** Browser patches resolve omitted credentials against the latest saved connection
     * under the same mutation lock and Room transaction as TV edits. */
    internal suspend fun patch(id: String, forceRevision: Boolean = false,
                               change: (Source, Connection) -> Pair<Source, Connection>): Unit =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                db.withTransaction {
                    val current = checkNotNull(dao.get(id)) { "Source missing" }.model()
                    val previous = cipher.open(dao.connection(id) ?: throw ProviderException(ProviderFailure.STORAGE))
                    val (next, connection) = change(current, previous)
                    require(next.id == current.id && next.kind == current.kind && next.enabled == current.enabled)
                    val updated = SourceInput.selection(next.copy(name = SourceInput.name(next.name)),
                        next.loadLive, next.loadMovies, next.loadSeries)
                    val validated = SourceInput.validate(current.kind, connection)
                    val sameProvider = previous.endpoint == validated.endpoint &&
                        previous.username == validated.username && previous.password == validated.password &&
                        previous.mac == validated.mac && previous.portalKey == validated.portalKey &&
                        previous.serial == validated.serial && previous.deviceId == validated.deviceId &&
                        previous.deviceId2 == validated.deviceId2 && previous.signature == validated.signature &&
                        previous.liveFormat == validated.liveFormat
                    val sameConnection = sameProvider && previous.userAgent == validated.userAgent &&
                        previous.epgUrl == validated.epgUrl && previous.epgShiftMinutes == validated.epgShiftMinutes
                    if (updated != current) check(dao.update(SourceRow.from(updated)) == 1)
                    if (forceRevision || !sameConnection || updated.loadLive != current.loadLive ||
                        updated.loadMovies != current.loadMovies || updated.loadSeries != current.loadSeries) {
                        stalkerSessions.remove(id)?.close()
                        xtreamSessions.remove(id)

                        vportalSessions.remove(id)?.api?.close()
                        xtreamVodSnapshots.invalidate(id)
                    }
                    if (forceRevision || !sameConnection) {
                        check(dao.updateConnection(cipher.seal(id, validated)) == 1)
                        if (!sameProvider) CatalogStore(db).invalidate(id)
                    }
                    Unit
                }
            }
        }
    /** A content switch is a source policy change, not a connection edit.
     * Keep the published catalogue for re-enable; all live readers filter loadLive.
     * Read current flags under the mutation lock to avoid reverting another switch. */
    internal suspend fun setContentEnabled(id: String, kind: MediaKind, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            stalkerLock.withLock {
                db.withTransaction {
                    val current = checkNotNull(dao.get(id)).model()
                    require(current.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER))
                    val next = SourceInput.selection(current,
                        if (kind == MediaKind.LIVE) enabled else current.loadLive,
                        if (kind == MediaKind.MOVIE) enabled else current.loadMovies,
                        if (kind == MediaKind.SERIES) enabled else current.loadSeries)
                    if (next != current) {
                        check(dao.update(SourceRow.from(next)) == 1)
                        stalkerSessions.remove(id)?.close()
                        xtreamSessions.remove(id)

                        vportalSessions.remove(id)?.api?.close()
                        xtreamVodSnapshots.invalidate(id)
                    }
                }
            }
        }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        stalkerLock.withLock {
            stalkerSessions.remove(id)?.close()
            xtreamSessions.remove(id)

            vportalSessions.remove(id)?.api?.close()
            xtreamVodSnapshots.invalidate(id)
            dao.setEnabled(id, enabled)
        }
    }
    suspend fun delete(id: String) {
        stalkerLock.withLock {
            stalkerSessions.remove(id)?.close()
            xtreamSessions.remove(id)

            vportalSessions.remove(id)?.api?.close()
            xtreamVodSnapshots.invalidate(id)
            dao.delete(id)
        }
    }
}
