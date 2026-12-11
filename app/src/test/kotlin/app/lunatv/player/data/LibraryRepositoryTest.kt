package app.lunatv.player.data

import android.app.Application
import androidx.room.Room
import app.lunatv.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class LibraryRepositoryTest {
    @Test fun vportalEpisodeHintsSurviveHistoryUpdatesWithoutStoringRoutes() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("portal", "Portal", SourceKind.VPORTAL, loadLive = false)
            db.sources().insert(SourceRow.from(source))
            val repository = LibraryRepository(db)
            val parent = "a".repeat(64)
            val episode = VodItem(VodKey(source.id, MediaKind.EPISODE, "$parent:2:" + "b".repeat(64)),
                "Episode 7", parentSeriesId = parent, season = 2, episode = 7,
                providerRoute = "{\"request\":{\"cmd\":\"play\",\"fid\":\"private\"}}",
                parentSeriesTitle = "Show", categoryId = "c".repeat(64))
            val item = LibraryItem.vod(episode)
            repository.record(item, WatchProgress(30_000L, 120_000L), 100L)
            repository.record(LibraryItem(item.key, item.title), WatchProgress(40_000L, 120_000L), 200L)
            val restored = LibraryRepository(db).entries.first().single()
            assertEquals(item, restored.item)
            assertEquals(40_000L, restored.progress.resumeMs)
            val raw = db.library().get(item.key.sourceId, item.key.kind.name, item.key.digest)!!
            assertFalse(raw.title.contains("private"))
            assertFalse(raw.title.contains("cmd"))
            assertEquals(item.key.mediaId, raw.mediaId)
            repository.clearHistory()
            assertTrue(repository.entries.first().isEmpty())
        } finally { db.close() }
    }

    @Test fun favoriteMetadataSurvivesHistoryAndExcludesPrivateRoutes() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            db.sources().insert(SourceRow.from(Source("source", "Source", SourceKind.XTREAM)))
            val repository = LibraryRepository(db)
            val key = VodKey("source", MediaKind.MOVIE, "42")
            val metadata = VodMetadata(title = "Display title", originalTitle = "Original", overview = "Description",
                year = 2024, runtimeMinutes = 90, poster = "https://image.tmdb.org/t/p/w500/poster.jpg",
                backdrop = "https://provider.test/private/password?token=secret", genres = listOf("Drama"),
                rating = 8.0, cast = listOf("Actor"), directors = listOf("Director"),
                externalIds = ExternalMediaIds(MetadataKind.MOVIE, 42L, "tt1234567"), trailerYoutubeId = "abcdefghijk")
            val saved = LibraryItem.vod(VodItem(key, "Film", metadata))
            repository.toggle(saved)
            repository.record(LibraryItem(LibraryKey.vod(key), "Film"), WatchProgress(30_000L, 120_000L))
            val restored = repository.entries.first().single()
            assertEquals(saved.metadata, restored.item.metadata)
            assertEquals(30_000L, restored.progress.resumeMs)
            assertNull(restored.item.metadata?.backdrop)
            assertEquals(metadata.poster, restored.item.metadata?.poster)
            assertEquals(saved.posterCacheKey, restored.item.posterCacheKey)
            assertEquals(saved.backdropCacheKey, restored.item.backdropCacheKey)
            assertEquals(64, restored.item.backdropCacheKey?.length)
            val row = db.library().get("source", "MOVIE", restored.item.key.digest)!!
            assertFalse(row.title.contains("token=secret"))
            repository.clearHistory()
            assertEquals(saved.metadata, repository.entries.first().single().item.metadata)
            repository.remove(saved.key, true)
            repository.updateFavoriteMetadata(saved)
            assertTrue(repository.entries.first().isEmpty())
        } finally { db.close() }
    }

    @Test fun liveFavoriteProjectionsExcludeHistoryAndVodAndRespectSourceIdentity() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.XTREAM)
            val other = Source("other", "Other", SourceKind.XTREAM)
            db.sources().insert(SourceRow.from(source))
            db.sources().insert(SourceRow.from(other))
            val repository = LibraryRepository(db)
            val live = LibraryItem(LibraryKey(source.id, MediaKind.LIVE, "channel"), "Live")
            val duplicate = LibraryItem(LibraryKey(other.id, MediaKind.LIVE, "channel"), "Other live")
            val movie = LibraryItem(LibraryKey(source.id, MediaKind.MOVIE, "channel"), "Movie")
            repository.record(live, WatchProgress(), 100L)
            repository.toggle(movie)
            assertFalse(repository.favorite(live.key).first())
            assertTrue(repository.favorite(movie.key).first())
            assertTrue(repository.liveFavoriteKeys.first().isEmpty())
            repository.toggle(live)
            assertTrue(repository.favorite(live.key).first())
            assertFalse(repository.favorite(duplicate.key).first())
            assertEquals(setOf(live.key), repository.liveFavoriteKeys.first())
            repository.clearHistory()
            assertEquals(setOf(live.key), repository.liveFavoriteKeys.first())
            repository.toggle(duplicate)
            assertEquals(setOf(live.key, duplicate.key), repository.liveFavoriteKeys.first())
            db.sources().delete(source.id)
            assertEquals(setOf(duplicate.key), repository.liveFavoriteKeys.first())
            assertFalse(repository.favorite(live.key).first())
            repository.toggle(duplicate)
            assertTrue(repository.liveFavoriteKeys.first().isEmpty())
        } finally { db.close() }
    }

    @Test fun startupUsesMostRecentWatchedLiveChannelNotFavoritesOrVod() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.XTREAM)
            db.sources().insert(SourceRow.from(source))
            val repository = LibraryRepository(db)
            val a = LibraryItem(LibraryKey(source.id, MediaKind.LIVE, "a"), "A")
            val b = LibraryItem(LibraryKey(source.id, MediaKind.LIVE, "b"), "B")
            repository.toggle(LibraryItem(LibraryKey(source.id, MediaKind.LIVE, "favorite"), "Favorite"))
            assertNull(repository.lastLive())
            repository.record(a, WatchProgress(), 100L)
            repository.record(b, WatchProgress(), 200L)
            repository.record(LibraryItem(LibraryKey(source.id, MediaKind.MOVIE, "film"), "Film"), WatchProgress(), 300L)
            assertEquals(b.key, repository.lastLive())
            repository.clearHistory()
            assertNull(repository.lastLive())
        } finally { db.close() }
    }

    @Test fun archiveHistoryIsSeparateRetainsVerifiedProgressAndClearsWithHistory() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.M3U)
            db.sources().insert(SourceRow.from(source))
            val repository = LibraryRepository(db)
            val live = LibraryItem(LibraryKey("source", MediaKind.LIVE, "channel"), "Live")
            val archive = ArchiveHistoryItem.from(
                GuideProgramme(GuideChannelKey("source", "channel"), "past", 1_000L, 301_000L, "Past"), "Channel")
            repository.toggle(live)
            repository.record(live, WatchProgress(), 100L)
            repository.recordArchive(archive, WatchProgress(120_000L, 300_000L), 200L)
            repository.recordArchive(archive, WatchProgress(), 300L)
            repository.recordArchive(archive, WatchProgress(10_000L, 300_000L), 150L)
            val snapshot = repository.snapshots.first()
            assertEquals(1, snapshot.entries.size)
            assertEquals(1, snapshot.archives.size)
            assertEquals(archive, snapshot.archives.single().item)
            assertEquals(120_000L, snapshot.archives.single().progress.resumeMs)
            assertEquals(300L, snapshot.archives.single().watchedAt)
            repository.removeArchive(archive.key)
            assertTrue(repository.snapshots.first().archives.isEmpty())
            repository.recordArchive(archive, WatchProgress(120_000L, 300_000L), 400L)
            repository.clearHistory()
            val cleared = repository.snapshots.first()
            assertTrue(cleared.archives.isEmpty())
            assertNotNull(cleared.entries.single().favoriteAt)
            assertNull(cleared.entries.single().watchedAt)
            repository.recordArchive(archive, WatchProgress(), 500L)
            db.sources().delete(source.id)
            assertTrue(repository.snapshots.first().archives.isEmpty())
        } finally { db.close() }
    }

    @Test fun bookmarkFromGuideDoesNotCreateHistoryAndKeepsDescriptionOnPlayback() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            db.sources().insert(SourceRow.from(Source("source", "Source", SourceKind.M3U)))
            val repository = LibraryRepository(db) { 1234L }
            val item = ArchiveHistoryItem.from(
                GuideProgramme(GuideChannelKey("source", "channel"), "past", 1_000L, 301_000L,
                    "Past", "Programme description", "private-catchup-id"), "Channel")
            repository.toggleArchiveFavorite(item)
            assertTrue(repository.archiveFavorite(item.key).first())
            val saved = repository.snapshots.first()
            assertTrue(saved.archives.isEmpty())
            assertEquals(item, saved.archiveFavorites.single().item)
            val raw = db.library().get("source", "ARCHIVE", item.key.digest)!!
            assertFalse(raw.mediaId.contains("private-catchup-id"))
            repository.recordArchive(item.copy(description = null), WatchProgress(60_000L, 300_000L), 2000L)
            assertEquals(item, repository.snapshots.first().archiveFavorites.single().item)
            repository.toggleArchiveFavorite(item)
            assertFalse(repository.archiveFavorite(item.key).first())
            assertTrue(repository.snapshots.first().archiveFavorites.isEmpty())
            assertEquals(60_000L, repository.snapshots.first().archives.single().progress.resumeMs)
        } finally { db.close() }
    }

    @Test fun futureArchiveBookmarkSurvivesHistoryClearAndTransitionsAtProgrammeEnd() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            db.sources().insert(SourceRow.from(Source("source", "Source", SourceKind.M3U)))
            val now = 1_800_000_000_000L
            val repository = LibraryRepository(db) { now }
            val item = ArchiveHistoryItem.from(GuideProgramme(GuideChannelKey("source", "channel"),
                "future", now + 10_800_000L, now + 14_400_000L, "Future"), "Channel")
            repository.toggleArchiveFavorite(item)
            repository.clearHistory()
            val saved = repository.snapshots.first()
            assertTrue(saved.archives.isEmpty())
            assertEquals(item, saved.archiveFavorites.single().item)
            assertEquals(ArchiveBookmarkTime.UPCOMING, ArchiveHistoryPolicy.bookmarkTime(item.key, now))
            assertEquals(ArchiveBookmarkTime.ON_AIR, ArchiveHistoryPolicy.bookmarkTime(item.key, item.key.startMs))
            assertEquals(ArchiveBookmarkTime.FINISHED, ArchiveHistoryPolicy.bookmarkTime(item.key, item.key.endMs))
        } finally { db.close() }
    }

    @Test fun archiveFavoritesSurviveHistoryClearAndPreserveProgressOnReplay() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            db.sources().insert(SourceRow.from(Source("source", "Source", SourceKind.M3U)))
            val repository = LibraryRepository(db) { 1234L }
            val item = ArchiveHistoryItem.from(
                GuideProgramme(GuideChannelKey("source", "channel"), "past", 1_000L, 301_000L, "Past"), "Channel")
            repository.recordArchive(item, WatchProgress(120_000L, 300_000L), 100L)
            repository.toggleArchiveFavorite(item.key)
            assertEquals(1234L, repository.snapshots.first().archiveFavorites.single().favoriteAt)
            repository.recordArchive(item, WatchProgress(150_000L, 300_000L), 200L)
            assertEquals(150_000L, repository.snapshots.first().archiveFavorites.single().progress.resumeMs)
            repository.clearHistory()
            val cleared = repository.snapshots.first()
            assertTrue(cleared.archives.isEmpty())
            assertEquals(item, cleared.archiveFavorites.single().item)
            assertEquals(0L, cleared.archiveFavorites.single().progress.resumeMs)
            repository.recordArchive(item, WatchProgress(60_000L, 300_000L), 300L)
            repository.removeArchive(item.key, favorite = true)
            val removed = repository.snapshots.first()
            assertTrue(removed.archiveFavorites.isEmpty())
            assertEquals(60_000L, removed.archives.single().progress.resumeMs)
            repository.toggleArchiveFavorite(item.key)
            repository.removeArchive(item.key)
            assertTrue(repository.snapshots.first().archives.isEmpty())
            assertEquals(item, repository.snapshots.first().archiveFavorites.single().item)
            db.sources().delete("source")
            assertTrue(repository.snapshots.first().archiveFavorites.isEmpty())
        } finally { db.close() }
    }

    @Test fun directProgressReadsOnlyWatchedIdentityAndRespectsHistoryClear() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.XTREAM)
            db.sources().insert(SourceRow.from(source))
            val repository = LibraryRepository(db)
            val item = LibraryItem(LibraryKey(source.id, MediaKind.MOVIE, "film"), "Film")
            repository.toggle(item)
            assertNull(repository.progress(item.key))
            val expected = WatchProgress(45000L, 120000L)
            repository.record(item, expected)
            assertEquals(expected, repository.progress(item.key))
            assertNull(repository.progress(item.key.copy(kind = MediaKind.EPISODE)))
            repository.clearHistory()
            assertNull(repository.progress(item.key))
            assertNotNull(repository.entries.first().single().favoriteAt)
        } finally { db.close() }
    }

    @Test fun unknownVodProgressPreservesVerifiedPositionAcrossSessions() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.XTREAM)
            db.sources().insert(SourceRow.from(source))
            val repository = LibraryRepository(db)
            val item = LibraryItem(LibraryKey(source.id, MediaKind.EPISODE, "12:42"), "Episode")
            repository.record(item, WatchProgress(45_000L, 120_000L), 100L)
            repository.record(item, WatchProgress(), 200L)
            assertEquals(45_000L, repository.entries.first().single().progress.resumeMs)
            repository.record(item, WatchProgress(0L, 120_000L), 300L)
            assertEquals(0L, repository.entries.first().single().progress.resumeMs)
            repository.record(item, WatchProgress(50_000L, 120_000L), 400L)
            repository.record(item, WatchProgress(completed = true), 500L)
            val completed = repository.entries.first().single().progress
            assertEquals(50_000L, completed.positionMs)
            assertTrue(completed.completed)
            assertEquals(0L, completed.resumeMs)
        } finally { db.close() }
    }

    @Test fun flagsAreIndependentAndDeletingSourceCascades() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.M3U)
            db.sources().insert(SourceRow.from(source))
            val key = LibraryKey("source", MediaKind.LIVE, "channel")
            val item = LibraryItem(key, "Title")
            val repository = LibraryRepository(db, now = { 100L })
            repository.toggle(item)
            repository.record(item, WatchProgress(), 200L)
            val both = repository.entries.first().single()
            assertEquals(100L, both.favoriteAt)
            assertEquals(200L, both.watchedAt)
            repository.record(item, WatchProgress(), 150L)
            assertEquals(200L, repository.entries.first().single().watchedAt)
            repository.clearHistory()
            val favorite = repository.entries.first().single()
            assertNull(favorite.watchedAt)
            assertNotNull(favorite.favoriteAt)
            db.sources().delete(source.id)
            assertTrue(repository.entries.first().isEmpty())
        } finally { db.close() }
    }
    @Test fun vodSourcesRespectIndependentStandardFlagsAndUnifiedPortalFlags() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val dao = db.sources()
            val candidates = listOf(
                Source("s", "Stalker", SourceKind.STALKER),
                Source("x", "Xtream", SourceKind.XTREAM),
                Source("m", "M3U", SourceKind.M3U),
                Source("v", "VPortal", SourceKind.VPORTAL),
                Source("d", "Disabled", SourceKind.STALKER, enabled = false),
                Source("n", "No movies", SourceKind.STALKER, loadMovies = false),
                Source("t", "No series", SourceKind.STALKER, loadSeries = false))
            for (source in candidates) {
                dao.insert(SourceRow.from(source))
                dao.insertConnection(ConnectionRow(source.id, "https://example.test/"))
            }
            assertEquals(listOf("t", "s", "v", "x"), dao.movieSources().first().map { it.id })
            assertEquals(SourceKind.STALKER.name, dao.movieSource("s")?.kind)
            assertEquals(listOf("n", "s", "v", "x"), dao.seriesSources().first().map { it.id })
            assertEquals(SourceKind.VPORTAL.name, dao.movieSource("v")?.kind)
            assertEquals(SourceKind.VPORTAL.name, dao.seriesSource("v")?.kind)
            val portal = candidates.single { it.id == "v" }
            assertEquals(listOf("v"), dao.vportalSources().first().map { it.id })
            dao.update(SourceRow.from(portal.copy(loadMovies = false)))
            assertNotNull(dao.movieSource("v"))
            assertNotNull(dao.seriesSource("v"))
            assertEquals(listOf("v"), dao.vportalSources().first().map { it.id })
            dao.update(SourceRow.from(portal.copy(loadSeries = false)))
            assertNotNull(dao.movieSource("v"))
            assertNotNull(dao.seriesSource("v"))
            assertEquals(listOf("v"), dao.vportalSources().first().map { it.id })
            dao.update(SourceRow.from(portal.copy(loadMovies = false, loadSeries = false)))
            assertTrue(dao.vportalSources().first().isEmpty())
            assertNull(dao.movieSource("v"))
            assertNull(dao.seriesSource("v"))
            dao.update(SourceRow.from(portal))
            assertEquals(listOf("v"), dao.vportalSources().first().map { it.id })
            dao.setEnabled("v", false)
            assertTrue(dao.vportalSources().first().isEmpty())
            assertNull(dao.movieSource("v"))
            assertNull(dao.seriesSource("v"))
            assertEquals(SourceKind.STALKER.name, dao.seriesSource("s")?.kind)
            assertNull(dao.seriesSource("t"))
            assertNull(dao.seriesSource("d"))
            assertNull(dao.movieSource("d"))
            assertNull(dao.movieSource("n"))
            dao.setEnabled("s", false)
            assertNull(dao.movieSource("s"))
        } finally { db.close() }
    }

    @Test fun xtreamMovieAndSeriesShareOneDecryptedClientUntilRevisionOrDisable() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            var decryptions = 0
            val cipher = ConnectionCipher(
                encryptPayload = { _, bytes -> EncryptedPayload(byteArrayOf(1), bytes.copyOf()) },
                decryptPayload = { _, _, bytes -> decryptions++; bytes.copyOf() })
            val repository = SourceRepository(db, cipher)
            val connection = Connection("https://example.test/", username = "u", password = "p")
            val source = repository.add("Xtream", SourceKind.XTREAM, connection)
            val movie = repository.movieSources.first().single()
            val series = repository.seriesSources.first().single()
            val a = repository.xtreamVodSession(movie, MediaKind.MOVIE)
            assertSame(a, repository.xtreamVodSession(series, MediaKind.SERIES))
            assertEquals(1, decryptions)
            repository.patch(source.id) { current, previous -> current.copy(name = "Renamed") to previous }
            val unchanged = repository.movieSources.first().single()
            assertEquals(movie.revision, unchanged.revision)
            assertSame(a, repository.xtreamVodSession(unchanged, MediaKind.MOVIE))
            assertEquals(2, decryptions)
            repository.edit(source.id, SourceKind.XTREAM, "Xtream", connection, true, true, true)
            val next = repository.movieSources.first().single()
            assertNotEquals(movie.revision, next.revision)
            assertNotSame(a, repository.xtreamVodSession(next, MediaKind.MOVIE))
            // One comparison at explicit settings save, plus the new revision's client.
            assertEquals(4, decryptions)
            repository.setEnabled(source.id, false)
            try {
                repository.xtreamVodSession(next, MediaKind.MOVIE)
                fail("Disabled source must not resolve")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
            repository.setEnabled(source.id, true)
            repository.xtreamVodSession(repository.movieSources.first().single(), MediaKind.MOVIE)
            assertEquals(5, decryptions)
        } finally { db.close() }
    }

}
