package app.lunatv.player.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.lunatv.core.*
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class CatalogStoreTest {
    private lateinit var db: LunaDatabase
    private lateinit var store: CatalogStore
    private val source = Source("source", "Saved", SourceKind.M3U)
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun open(name: String? = null): LunaDatabase {
        val builder = if (name == null) Room.inMemoryDatabaseBuilder(context, LunaDatabase::class.java)
            else Room.databaseBuilder(context, LunaDatabase::class.java, name)
        return builder.fallbackToDestructiveMigrationFrom(1, 2, 3).allowMainThreadQueries().build()
    }
    private fun seed(target: LunaDatabase = db) = runBlocking {
        target.sources().insert(SourceRow.from(source))
        target.sources().insertConnection(ConnectionRow(source.id, "https://list.test/m3u"))
    }
    private fun row(ticket: CatalogTicket, ordinal: Int = ticket.nextOrdinal) =
        CatalogPayload.entry(ticket, ordinal, M3uChannel("Channel $ordinal", "https://stream.test/$ordinal",
            null, null, null, null, null, emptyMap(), M3uCatchup(null, null, null, null), emptyMap()))
    private fun publish(entries: Int = 1): CatalogTicket {
        val ticket = store.begin(source.id)
        store.append(ticket, (0 until entries).map { row(ticket, it) })
        store.publish(ticket, entries, 0, 0)
        return ticket
    }
    @Before fun setup() { db = open(); store = CatalogStore(db); seed() }
    @After fun cleanup() { db.close() }

    @Test fun xtreamImportPublishesOpaqueLocatorsAndKeepsLastSnapshotOnFailure() = runBlocking {
        MockWebServer().use { server ->
            val xtream = Source("xc", "Xtream", SourceKind.XTREAM)
            val endpoint = server.url("/panel/").toString()
            val connection = Connection(endpoint, "login", "private-password", liveFormat = "HLS")
            db.sources().insert(SourceRow.from(xtream))
            db.sources().insertConnection(ConnectionRow(xtream.id, endpoint, liveFormat = "HLS"))
            val importer = M3uCatalogImporter(store, ConnectionCipher(), this, openConnection = { connection })
            fun login() = MockResponse().setBody("""{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["m3u8"]}}""")
            fun categories() = MockResponse().setBody("""[{"category_id":"1","category_name":"News","parent_id":0}]""")
            server.enqueue(login())
            server.enqueue(categories())
            server.enqueue(MockResponse().setBody("""[{"stream_id":42,"name":"News HD","category_id":1,"epg_channel_id":"news.test","tv_archive":1,"tv_archive_duration":7}]"""))
            assertEquals(CatalogSummary("xc", 1, 0, 0), importer.importXtream("xc"))
            val stored = db.catalog().publishedPage("xc", 0, 10).single()
            assertEquals("xtream:42:m3u8", stored.url)
            assertEquals("News", stored.groupName)
            assertEquals("news.test", stored.tvgId)
            assertEquals(7, JSONObject(stored.attributesJson).getInt("tv_archive_duration"))
            assertEquals(7, stored.catchupDays)
            assertEquals("xc", stored.catchupType)
            assertFalse(stored.url.contains("private-password"))
            val reader = CatalogReader(db, openXtreamConnection = { connection })
            val source = reader.sources.first().single { it.sourceId == "xc" }
            val row = reader.index(source).page(null, 0).single()
            assertEquals(endpoint + "live/login/private-password/42.m3u8", reader.resolve(row.ref).url)
            val guide = reader.guideInput(listOf(row.ref))!!
            assertTrue(guide.authenticatedXmltv)
            assertTrue(guide.urls.isEmpty())
            assertNotNull(guide.automaticRevision)
            assertEquals(listOf(endpoint + "xmltv.php?username=login&password=private-password"),
                reader.guideDownloadUrls(row.ref, guide))
            assertFalse(guide.fingerprint(row.ref).contains("private-password"))
            assertNull(db.catalog().run("xc")?.headerJson)
            val now = 1_800_000_000_000L
            val key = GuideChannelKey.live(row)
            val programme = GuideProgramme(key, "past", now - 7_200_000L, now - 3_600_000L, "Past")
            assertEquals(mapOf(key to setOf("past")), reader.archiveProgrammeIds(
                listOf(row.ref), listOf(GuideSchedule(key, listOf(programme))), now))
            assertEquals(ArchiveDiagnostic.READY, reader.archiveDiagnostic(row.ref, programme, now))
            val archive = reader.resolveArchiveSegment(row.ref, programme, 60_000L, now)
            assertTrue(archive.stream.url.startsWith(endpoint + "timeshift/login/private-password/59/"))
            assertTrue(archive.stream.url.endsWith("/42.m3u8"))
            assertEquals(60_000L, archive.serverSeekStepMs)
            val manual = CatalogReader(db, openXtreamConnection = { error("Global guide needs no decryption") }) {
                listOf("https://guide.test/xmltv")
            }.guideInput(listOf(row.ref))!!
            assertFalse(manual.authenticatedXmltv)
            assertTrue(manual.shared)
            server.enqueue(login())
            server.enqueue(categories())
            server.enqueue(MockResponse().setBody("""[{"stream_id":43,"name":"Valid"},{"stream_id":null,"name":"Broken"}]"""))
            try {
                importer.importXtream("xc")
                fail("Expected import failure")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.INVALID_RESPONSE, e.reason) }
            assertEquals(stored.generation, db.catalog().publishedPage("xc", 0, 10).single().generation)
            assertEquals(endpoint + "live/login/private-password/42.m3u8", reader.resolve(row.ref).url)
        }
    }

    @Test fun stalkerImportPublishesCommandsAndFreshPlaybackWithoutReplacingFailedSnapshot() = runBlocking {
        MockWebServer().use { server ->
            val cipher = ConnectionCipher()
            val sources = SourceRepository(db, cipher)
            val source = sources.add("Stalker", SourceKind.STALKER,
                Connection(server.url("/portal.php").toString(), mac = "00:1A:79:11:22:33"))
            val importer = M3uCatalogImporter(store, cipher, this, stalkerSession = sources::stalkerSession)
            fun reply(body: String) = MockResponse().setBody(body)
            server.enqueue(reply("""{"js":{"token":"private-token"}}"""))
            server.enqueue(reply("""{"js":{"id":"registered","auth":1}}"""))
            server.enqueue(reply("""{"js":[{"id":"1","title":"News"}]}"""))
            server.enqueue(reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"channel-a","name":"News","tv_genre_id":"1","xmltv_id":"news","cmd":"ffmpeg http://localhost/42"}]}}"""))
            assertEquals(CatalogSummary(source.id, 1, 0, 0), importer.importStalker(source.id))
            val saved = db.catalog().publishedPage(source.id, 0, 10).single()
            assertEquals("stalker:ffmpeg http://localhost/42", saved.url)
            assertEquals("News", saved.groupName)
            assertNull(saved.authCiphertext)
            assertNull(saved.catchupDays)
            val reader = CatalogReader(db, stalkerSession = sources::stalkerSession)
            val listing = reader.index(reader.sources.first().single { it.sourceId == source.id }).page(null, 0).single()
            server.enqueue(reply("""{"js":{"cmd":"ffmpeg https://media.test/one.ts"}}"""))
            server.enqueue(reply("""{"js":{"cmd":"ffmpeg https://media.test/two.ts"}}"""))
            assertEquals("https://media.test/one.ts", reader.resolve(listing.ref).url)
            assertEquals("https://media.test/two.ts", reader.resolve(listing.ref).url)
            assertEquals(6, server.requestCount)
            server.enqueue(reply("""{"js":[{"id":"1","title":"News"}]}"""))
            server.enqueue(reply("""{"js":{"total_items":2,"data":[]}}"""))
            val failure = try { importer.importStalker(source.id); error("Expected failure") }
                catch (e: ProviderException) { e }
            assertEquals(ProviderFailure.INCOMPLETE, failure.reason)
            assertEquals(saved.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
            sources.setEnabled(source.id, false)
            assertTrue(reader.sources.first().none { it.sourceId == source.id })
            val disabled = try { reader.resolve(listing.ref); error("Expected disabled source") }
                catch (e: ProviderException) { e }
            assertEquals(ProviderFailure.UNSUPPORTED, disabled.reason)
            assertEquals(8, server.requestCount)
        }
    }

    @Test fun xtreamMovieCatalogFiltersBeforePagingAndRejectsChangedSource() = runBlocking {
        MockWebServer().use { server ->
            val cipher = ConnectionCipher(
                encryptPayload = { _, data -> EncryptedPayload(byteArrayOf(1), data.copyOf()) },
                decryptPayload = { _, _, data -> data.copyOf() })
            val sources = SourceRepository(db, cipher)
            val connection = Connection(server.url("/panel/").toString(), "user", "private-password")
            val source = sources.add("Films", SourceKind.XTREAM, connection, live = false, movies = true, series = false)
            val selected = sources.movieSources.first().single()
            val repo = XtreamMovieRepository(selected, sources)
            fun json(range: IntRange, category: String) = range.joinToString(",", "[", "]") { i ->
                """{"stream_id":$i,"name":"Film $i","category_id":"$category","year":2024,"container_extension":"mp4"}"""
            }
            server.enqueue(MockResponse().setBody(json(1..55, "1")))
            val first = repo.queryPage(MediaKind.MOVIE, "1", VodQuery(year = 2024), null)
            assertEquals(50, first.items.size)
            assertEquals(55L, first.total)
            val second = repo.queryPage(MediaKind.MOVIE, "1", VodQuery(year = 2024), first.next)
            assertEquals(5, second.items.size)
            assertNull(second.next)
            assertEquals(1, server.requestCount)
            assertEquals("1", server.takeRequest().requestUrl!!.queryParameter("category_id"))
            server.enqueue(MockResponse().setBody(json(56..110, "2")))
            val match = repo.queryPage(MediaKind.MOVIE, "2", VodQuery(text = "Film 110"), null)
            assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("category_id"))
            assertEquals("110", match.items.single().key.mediaId)
            val movie = VodKey(source.id, MediaKind.MOVIE, "110")
            server.enqueue(MockResponse().setBody("""{"movie_data":{"stream_id":110,"name":"Film 110","container_extension":"mp4"}}"""))
            assertEquals(server.url("/panel/movie/user/private-password/110.mp4").toString(), repo.resolve(movie).url)
            sources.setEnabled(source.id, false)
            assertTrue(sources.movieSources.first().isEmpty())
            try {
                repo.page(MediaKind.MOVIE, null, null)
                fail("Disabled source must not read cached data")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun xtreamSeriesUsesRealEpisodesAndResolvesHistoryAgainstCurrentProvider() = runBlocking {
        MockWebServer().use { server ->
            val cipher = ConnectionCipher(
                encryptPayload = { _, data -> EncryptedPayload(byteArrayOf(1), data.copyOf()) },
                decryptPayload = { _, _, data -> data.copyOf() })
            val sources = SourceRepository(db, cipher)
            val source = sources.add("Shows", SourceKind.XTREAM,
                Connection(server.url("/panel/").toString(), "user", "private-password"),
                live = false, movies = false, series = true)
            assertTrue(sources.movieSources.first().isEmpty())
            val selected = sources.seriesSources.first().single()
            val repo = XtreamSeriesRepository(selected, sources)
            server.enqueue(MockResponse().setBody("""[{"series_id":12,"name":"Show","category_id":"1","year":2024}]"""))
            val series = repo.queryPage(MediaKind.SERIES, "1", VodQuery(text = "show"), null).items.single().key
            val episodeJson = (1..52).joinToString(",", "[", "]") { i ->
                """{"id":"$i","episode_num":$i,"title":"Episode $i","season":1,"container_extension":"mp4"}"""
            }
            val info = """{"info":{"name":"Show"},"seasons":[{"season_number":2}],"episodes":{"1":$episodeJson}}"""
            server.enqueue(MockResponse().setBody(info))
            assertEquals(listOf(VodSeason(1)), repo.seasons(series))
            assertEquals("Show", repo.details(series).title)
            val first = repo.episodes(series, 1, null)
            assertEquals(50, first.items.size)
            val last = repo.episodes(series, 1, first.next)
            assertEquals(2, last.items.size)
            val key = last.items.last().key
            assertEquals("12:52", key.mediaId)
            assertEquals(2, server.requestCount)
            val history = XtreamSeriesRepository(selected, sources)
            server.enqueue(MockResponse().setBody(info))
            assertEquals(server.url("/panel/series/user/private-password/52.mp4").toString(), history.resolve(key).url)
            server.enqueue(MockResponse().setBody("""{"info":{"name":"Show"},"episodes":{}}"""))
            try {
                history.resolve(key)
                fail("Removed episode must not play")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
            sources.setEnabled(source.id, false)
            assertTrue(sources.seriesSources.first().isEmpty())
            try {
                repo.seasons(series)
                fail("Disabled source must not read cached data")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun stagingIsInvisibleAndPartialMetadataPublishesTogether() {
        val first = publish()
        val second = store.begin(source.id)
        store.append(second, listOf(row(second), row(second, 1)))
        assertEquals(first.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
        assertEquals(1, db.catalog().summary(source.id)?.entries)
        store.publish(second, 2, 3, 2, "{}")
        val rows = db.catalog().publishedPage(source.id, 0, 10)
        assertEquals(listOf(0, 1), rows.map { it.ordinal })
        assertTrue(rows.all { it.generation == second.generation })
        assertEquals(CatalogSummary(source.id, 2, 3, 2), db.catalog().summary(source.id))
        assertEquals("{}", db.catalog().run(source.id)?.headerJson)
        store.discard(second) // Cleanup must never delete a published generation.
        assertEquals(2, db.catalog().publishedPage(source.id, 0, 10).size)
    }

    @Test fun cancellationDuringCommitRollsBackPointerAndDeletion() {
        val old = publish()
        val next = store.begin(source.id)
        store.append(next, listOf(row(next)))
        var checks = 0
        assertThrows(CancellationException::class.java) {
            store.publish(next, 1, 0, 0, checkCanceled = {
                if (++checks == 2) throw CancellationException()
            })
        }
        store.discard(next)
        assertEquals(old.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
    }

    @Test fun newerGenerationRejectsOldAppendPublishAndCleanup() {
        publish()
        val old = store.begin(source.id)
        store.append(old, listOf(row(old)))
        val next = store.begin(source.id)
        assertThrows(StaleCatalogImport::class.java) { store.append(old, listOf(row(old))) }
        assertThrows(StaleCatalogImport::class.java) { store.publish(old, 1, 0, 0) }
        store.discard(old)
        assertEquals(next.generation, db.catalog().run(source.id)?.requestedGeneration)
        store.append(next, listOf(row(next)))
        store.publish(next, 1, 0, 0)
        assertEquals(next.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
    }

    @Test fun changedConnectionAndRemovedSourceCannotPublish() {
        val old = publish()
        val next = store.begin(source.id)
        store.append(next, listOf(row(next)))
        runBlocking { db.sources().updateConnection(ConnectionRow(source.id, "https://list.test/changed")) }
        assertThrows(StaleCatalogImport::class.java) { store.publish(next, 1, 0, 0) }
        store.discard(next)
        assertEquals(old.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
        val deleted = store.begin(source.id)
        runBlocking { db.sources().delete(source.id) }
        assertThrows(StaleCatalogImport::class.java) { store.append(deleted, listOf(row(deleted))) }
        assertNull(db.catalog().run(source.id))
        assertTrue(db.catalog().publishedPage(source.id, 0, 10).isEmpty())
    }

    @Test fun boundedOrderedBatchesCannotPublishEmptyOrMismatchedCounts() {
        val ticket = store.begin(source.id)
        assertThrows(IllegalArgumentException::class.java) { store.publish(ticket, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { store.append(ticket, listOf(row(ticket, 1))) }
        val huge = CatalogPayload.entry(ticket, 0, M3uChannel("X".repeat(256 * 1024 + 1), "https://stream.test/1",
            null, null, null, null, null, emptyMap(), M3uCatchup(null, null, null, null), emptyMap()))
        assertThrows(CatalogImportLimit::class.java) { store.append(ticket, listOf(huge)) }
        repeat(3) {
            store.append(ticket, List(100) { index -> row(ticket, ticket.nextOrdinal + index) })
        }
        assertThrows(IllegalArgumentException::class.java) { store.publish(ticket, 299, 0, 0) }
        assertNull(db.catalog().summary(source.id))
        store.publish(ticket, 300, 0, 0)
        assertEquals(listOf(150, 151), db.catalog().publishedPage(source.id, 150, 2).map { it.ordinal })
    }

    @Test fun reopeningKeepsPublishedCatalogAndRecoversAbandonedStaging() {
        val name = "catalog-restart.db"
        context.deleteDatabase(name)
        db.close(); db = open(name); store = CatalogStore(db); seed()
        val old = publish()
        val interrupted = store.begin(source.id)
        store.append(interrupted, listOf(row(interrupted)))
        db.close(); db = open(name); store = CatalogStore(db)
        assertEquals(old.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
        store.begin(source.id)
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM catalog_entries").use {
            assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
        }
        db.close(); context.deleteDatabase(name)
    }

    @Test fun realLoaderLateParseFailureDiscardsAlreadyFlushedBatch() {
        val old = publish()
        MockWebServer().use { server ->
            val playlist = "#EXTM3U\n" + (1..510).joinToString("\n") {
                "#EXTINF:-1,Channel $it\nhttps://stream.test/$it"
            } + "\n#EXT-X-ENDLIST\n"
            server.enqueue(MockResponse().setBody(playlist))
            server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/list").toString()) })
                try { importer.import(source.id); fail("Late HLS error must fail the whole import") }
                catch (e: M3uLoadException) { assertEquals(M3uLoadFailure.INVALID_PLAYLIST, e.reason) }
            }
            assertEquals(old.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
            assertNull(db.catalog().run(source.id)?.requestedGeneration)
            db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM catalog_entries").use {
                assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
            }
        }
    }

    @Test fun realLoaderSuccessfulImportPublishesAndRetainsDuplicateEntries() {
        MockWebServer().use { server ->
            val playlist = "#EXTM3U url-tvg=\"https://guide.test/epg?key=private\"\n" +
                (1..105).joinToString("\n") {
                    "#EXTINF:-1 group-title=\"Group\",Same\nhttps://stream.test/same?token=private|Authorization=Bearer%20private&Cookie=session%3Dvalue"
                }
            server.enqueue(MockResponse().setBody(playlist)); server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/list").toString(), userAgent = "Luna test") })
                assertEquals(105, importer.import(source.id).entries)
            }
            assertEquals("Luna test", server.takeRequest().getHeader("User-Agent"))
            assertEquals(105, db.catalog().summary(source.id)?.entries)
            assertEquals(105, db.catalog().publishedPage(source.id, 0, 200).size)
            val payload = db.catalog().publishedPage(source.id, 104, 1).single()
            assertEquals("Same", payload.title)
            assertNull(payload.authNonce)
            assertNull(payload.authCiphertext)
            assertTrue(payload.url.endsWith("token=private"))
            assertEquals("Bearer private", JSONObject(payload.headersJson).getString("Authorization"))
            assertEquals("session=value", JSONObject(payload.headersJson).getString("Cookie"))
        }
    }

    @Test fun canceledHttpImportLeavesPreviousCatalogAndClearsRequestedGeneration() {
        val old = publish()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)); server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/blocked").toString()) })
                val pending = async(kotlinx.coroutines.Dispatchers.Default) { importer.import(source.id) }
                assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                pending.cancel(); pending.join()
                // The worker is another child of this scope; runBlocking waits for its cleanup.
            }
            assertEquals(old.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
            assertNull(db.catalog().run(source.id)?.requestedGeneration)
        }
    }

    @Test fun payloadKeepsMetadataWithoutClaimingArchiveSupport() {
        val entry = M3uChannel("Title", "https://provider.test/stream?token=private", "Group", "id",
            null, null, "12", mapOf("Authorization" to "secret"),
            M3uCatchup("default", "https://provider.test/archive", 3, null), mapOf("custom" to "value"))
        val ticket = store.begin(source.id)
        val row = CatalogPayload.entry(ticket, 0, entry)
        assertEquals(entry.url, row.url)
        assertEquals("secret", JSONObject(row.headersJson).getString("Authorization"))
        assertNull(row.authNonce)
        assertNull(row.authCiphertext)
        assertEquals(3, row.catchupDays)
        assertNull(row.tvgName)
        assertFalse(ticket.toString().contains("private"))

    }
    @Test fun stalkerPartialImportPublishesVerifiedRowsAndRetainsUnseenPreviousChannels() = runBlocking {
        val stalker = Source("st", "Stalker", SourceKind.STALKER)
        db.sources().insert(SourceRow.from(stalker))
        db.sources().insertConnection(ConnectionRow(stalker.id, "https://portal.test/c/"))
        fun append(ticket: CatalogTicket, id: String, title: String) {
            store.append(ticket, listOf(CatalogPayload.stalkerLive(ticket, ticket.nextOrdinal,
                StalkerApi.LiveChannel(id, title, "g", null, null, null, "cmd-$id"), "Group")))
        }
        val old = store.begin(stalker.id, SourceKind.STALKER)
        append(old, "1", "Old one")
        append(old, "2", "Old two")
        store.publish(old, 2, 0, 0)
        val next = store.begin(stalker.id, SourceKind.STALKER)
        append(next, "1", "Updated one")
        append(next, "3", "New three")
        val partial = store.publishPartialStalker(next, 81, ProviderFailure.INVALID_RESPONSE)
        assertTrue(partial.partial)
        assertEquals(3, partial.entries)
        assertEquals(partial, db.catalog().summary(stalker.id))
        assertEquals(listOf("Updated one", "New three", "Old two"),
            db.catalog().publishedPage(stalker.id, 0, 10).map { it.title })
        assertEquals(81, JSONObject(db.catalog().run(stalker.id)!!.headerJson!!).getInt("failedPage"))
        store.discard(next)
        assertEquals(3, db.catalog().publishedPage(stalker.id, 0, 10).size)
        val completed = store.begin(stalker.id, SourceKind.STALKER)
        append(completed, "1", "Updated one")
        assertFalse(store.publish(completed, 1, 0, 0).partial)
        assertEquals(1, db.catalog().publishedPage(stalker.id, 0, 10).size)
    }

    @Test fun firstStalkerPartialImportSurvivesDiscardAndCancellationDoesNotPublish() = runBlocking {
        val stalker = Source("first", "First", SourceKind.STALKER)
        db.sources().insert(SourceRow.from(stalker))
        db.sources().insertConnection(ConnectionRow(stalker.id, "https://portal.test/c/"))
        fun stage(): CatalogTicket {
            val ticket = store.begin(stalker.id, SourceKind.STALKER)
            store.append(ticket, listOf(CatalogPayload.stalkerLive(ticket, 0,
                StalkerApi.LiveChannel("1", "One", null, null, null, null, "cmd"), null)))
            return ticket
        }
        val interrupted = stage()
        assertThrows(CancellationException::class.java) {
            store.publishPartialStalker(interrupted, 2, ProviderFailure.NETWORK) { throw CancellationException() }
        }
        store.discard(interrupted)
        assertNull(db.catalog().summary(stalker.id))
        val partial = stage()
        store.publishPartialStalker(partial, 2, ProviderFailure.NETWORK)
        store.discard(partial)
        assertTrue(db.catalog().summary(stalker.id)!!.partial)
        assertEquals("One", db.catalog().publishedPage(stalker.id, 0, 1).single().title)
    }

    @Test fun disablingStalkerLiveContentHidesExistingCatalogAndEpgWithoutDeletingIt() = runBlocking {
        val sources = SourceRepository(db, ConnectionCipher())
        val stalker = sources.add("Stalker", SourceKind.STALKER,
            Connection("https://portal.test/c/", mac = "00:1A:79:11:22:33"))
        val ticket = store.begin(stalker.id, SourceKind.STALKER)
        store.append(ticket, listOf(CatalogPayload.stalkerLive(ticket, 0,
            StalkerApi.LiveChannel("1", "One", null, null, null, null, "cmd"), null)))
        store.publish(ticket, 1, 0, 0)
        val reader = CatalogReader(db)
        val epgDb = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java).build()
        try {
            val epg = EpgService(reader, EpgCacheStore(epgDb))
            val before = reader.sources.first().single { it.sourceId == stalker.id }
            val ref = reader.index(before).page(null, 0).single().ref
            val revision = db.sources().connection(stalker.id)?.revision
            sources.setContentEnabled(stalker.id, MediaKind.LIVE, false)
            assertFalse(requireNotNull(db.sources().get(stalker.id)).loadLive)
            assertTrue(reader.sources.first().none { it.sourceId == stalker.id })
            assertTrue(epg.sources.first().none { it.sourceId == stalker.id })
            assertTrue(sources.movieSources.first().any { it.id == stalker.id })
            assertTrue(sources.seriesSources.first().any { it.id == stalker.id })
            assertEquals(ticket.generation, db.catalog().publishedPage(stalker.id, 0, 1).single().generation)
            assertEquals(revision, db.sources().connection(stalker.id)?.revision)
            try { reader.index(before); fail("Disabled catalogue must not load") } catch (_: CatalogChanged) {}
            sources.setContentEnabled(stalker.id, MediaKind.LIVE, true)
            assertEquals(before, reader.sources.first().single { it.sourceId == stalker.id })
            assertEquals(ref.stableId, reader.index(before).page(null, 0).single().ref.stableId)
        } finally { epgDb.close() }
    }

    @Test fun changingGuideOrNameRetainsLiveCatalogueButChangingAccountInvalidatesIt() = runBlocking {
        val sources = SourceRepository(db, ConnectionCipher(
            encryptPayload = { _, data -> EncryptedPayload(byteArrayOf(1), data.copyOf()) },
            decryptPayload = { _, _, data -> data.copyOf() }))
        val source = sources.add("Live", SourceKind.XTREAM, Connection("https://panel.test/", "user", "password"))
        val ticket = store.begin(source.id, SourceKind.XTREAM)
        store.append(ticket, listOf(CatalogPayload.xtreamLive(ticket, 0,
            XtreamApi.LiveChannel("1", "One", null, null, null, null, null), "Group", "ts")))
        store.publish(ticket, 1, 0, 0)
        sources.rename(source.id, "Renamed")
        assertEquals(ticket.generation, db.catalog().publishedPage(source.id, 0, 1).single().generation)
        sources.edit(source.id, SourceKind.XTREAM, "Renamed",
            Connection("https://panel.test/", "user", "password", epgUrl = "https://epg.test/guide.xml"),
            true, true, true)
        assertEquals(ticket.generation, db.catalog().publishedPage(source.id, 0, 1).single().generation)
        sources.edit(source.id, SourceKind.XTREAM, "Renamed",
            Connection("https://panel.test/", "other", "password"), true, true, true)
        assertNull(db.catalog().summary(source.id))
    }


    @Test fun logoCountsOnlyIncludePublishedRows() = runBlocking {
        assertEquals(CatalogLogoCounts(0, 0), db.catalog().logoCounts(source.id))
        val first = store.begin(source.id)
        fun logoRow(ticket: CatalogTicket, ordinal: Int, logo: String?) =
            CatalogPayload.entry(ticket, ordinal, M3uChannel("Channel $ordinal", "https://stream.test/$ordinal",
                null, null, null, logo, null, emptyMap(), M3uCatchup(null, null, null, null), emptyMap()))
        store.append(first, listOf(logoRow(first, 0, "https://logos.test/one.png"), logoRow(first, 1, null)))
        assertEquals(CatalogLogoCounts(0, 0), db.catalog().logoCounts(source.id))
        store.publish(first, 2, 0, 0)
        assertEquals(CatalogLogoCounts(2, 1), db.catalog().logoCounts(source.id))
        val second = store.begin(source.id)
        store.append(second, listOf(logoRow(second, 0, null)))
        assertEquals(CatalogLogoCounts(2, 1), db.catalog().logoCounts(source.id))
        store.publish(second, 1, 0, 0)
        assertEquals(CatalogLogoCounts(1, 0), db.catalog().logoCounts(source.id))
    }

}
