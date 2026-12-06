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
        return builder.addMigrations(LunaMigrations.FROM_1_TO_2, LunaMigrations.FROM_2_TO_3).allowMainThreadQueries().build()
    }
    private fun seed(target: LunaDatabase = db) = runBlocking {
        target.sources().insert(SourceRow.from(source))
        target.sources().insertConnection(ConnectionRow(source.id, byteArrayOf(1, 2), byteArrayOf(3, 4)))
    }
    private fun row(ticket: CatalogTicket, ordinal: Int = ticket.nextOrdinal) =
        CatalogEntryRow(source.id, ticket.generation, ordinal, byteArrayOf(7), byteArrayOf(8))
    private fun publish(entries: Int = 1): CatalogTicket {
        val ticket = store.begin(source.id)
        store.append(ticket, (0 until entries).map { row(ticket, it) })
        store.publish(ticket, entries, 0, 0)
        return ticket
    }
    @Before fun setup() { db = open(); store = CatalogStore(db); seed() }
    @After fun cleanup() { db.close() }

    @Test fun stagingIsInvisibleAndPartialMetadataPublishesTogether() {
        val first = publish()
        val second = store.begin(source.id)
        store.append(second, listOf(row(second), row(second, 1)))
        assertEquals(first.generation, db.catalog().publishedPage(source.id, 0, 10).single().generation)
        assertEquals(1, db.catalog().summary(source.id)?.entries)
        store.publish(second, 2, 3, 2, EncryptedPayload(byteArrayOf(9), byteArrayOf(10)))
        val rows = db.catalog().publishedPage(source.id, 0, 10)
        assertEquals(listOf(0, 1), rows.map { it.ordinal })
        assertTrue(rows.all { it.generation == second.generation })
        assertEquals(CatalogSummary(source.id, 2, 3, 2), db.catalog().summary(source.id))
        assertArrayEquals(byteArrayOf(10), db.catalog().run(source.id)?.headerCiphertext)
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
        runBlocking { db.sources().updateConnection(ConnectionRow(source.id, byteArrayOf(5), byteArrayOf(6))) }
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
        val huge = CatalogEntryRow(source.id, ticket.generation, 0, byteArrayOf(1), ByteArray(256 * 1024 + 1))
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

    @Test fun recordedV1MigratesWithoutChangingEncryptedConnections() {
        val name = "migration-v1.db"
        context.deleteDatabase(name)
        val schema = javaClass.classLoader!!.getResourceAsStream(
            "app.lunatv.player.data.LunaDatabase/1.json")!!.bufferedReader().use { JSONObject(it.readText()) }
            .getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(sql: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        repeat(entities.length()) { index ->
                            val entity = entities.getJSONObject(index)
                            sql.execSQL(entity.getString("createSql").replace(
                                "${'$'}{TABLE_NAME}", entity.getString("tableName")))
                        }
                        val setup = schema.getJSONArray("setupQueries")
                        repeat(setup.length()) { sql.execSQL(setup.getString(it)) }
                    }
                    override fun onUpgrade(sql: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build())
        helper.writableDatabase.execSQL("INSERT INTO sources VALUES (?, ?, ?, ?, ?, ?, ?)",
            arrayOf(source.id, source.name, "M3U", 1, 1, 1, 1))
        helper.writableDatabase.execSQL("INSERT INTO connections VALUES (?, ?, ?)",
            arrayOf(source.id, byteArrayOf(1, 2), byteArrayOf(3, 4)))
        helper.close()
        val migrated = open(name)
        try {
            // Room validates the migrated SQL against its generated v3 schema on open.
            assertEquals(3, migrated.openHelper.writableDatabase.version)
            runBlocking {
                assertEquals(source, migrated.sources().get(source.id)?.model())
                val saved = migrated.sources().connection(source.id)!!
                assertArrayEquals(byteArrayOf(1, 2), saved.nonce)
                assertArrayEquals(byteArrayOf(3, 4), saved.ciphertext)
            }
            assertNull(migrated.catalog().summary(source.id))
            CatalogStore(migrated).begin(source.id)
        } finally { migrated.close(); context.deleteDatabase(name) }
    }


    @Test fun recordedV2MigratesWithoutLosingPublishedCatalog() {
        val name = "migration-v2.db"
        context.deleteDatabase(name)
        val schema = javaClass.classLoader!!.getResourceAsStream(
            "app.lunatv.player.data.LunaDatabase/2.json")!!.bufferedReader().use { JSONObject(it.readText()) }
            .getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(sql: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        repeat(entities.length()) { index ->
                            val entity = entities.getJSONObject(index)
                            sql.execSQL(entity.getString("createSql").replace(
                                "${'$'}{TABLE_NAME}", entity.getString("tableName")))
                        }
                        val setup = schema.getJSONArray("setupQueries")
                        repeat(setup.length()) { sql.execSQL(setup.getString(it)) }
                    }
                    override fun onUpgrade(sql: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build())
        helper.writableDatabase.execSQL("INSERT INTO sources VALUES (?, ?, ?, ?, ?, ?, ?)",
            arrayOf(source.id, source.name, "M3U", 1, 1, 1, 1))
        helper.writableDatabase.execSQL("INSERT INTO connections VALUES (?, ?, ?)",
            arrayOf(source.id, byteArrayOf(1, 2), byteArrayOf(3, 4)))
        helper.writableDatabase.execSQL("INSERT INTO catalog_runs (sourceId,publishedGeneration,entries,skipped,unsupported) VALUES (?,?,?,?,?)",
            arrayOf(source.id, "published", 1, 0, 0))
        helper.writableDatabase.execSQL("INSERT INTO catalog_entries VALUES (?,?,?,?,?)",
            arrayOf(source.id, "published", 0, byteArrayOf(7), byteArrayOf(8)))
        helper.close()
        val migrated = open(name)
        try {
            // Room validates the migrated SQL against its generated v3 schema on open.
            assertEquals(3, migrated.openHelper.writableDatabase.version)
            runBlocking {
                assertEquals(source, migrated.sources().get(source.id)?.model())
                val saved = migrated.sources().connection(source.id)!!
                assertArrayEquals(byteArrayOf(1, 2), saved.nonce)
                assertArrayEquals(byteArrayOf(3, 4), saved.ciphertext)
            }
            assertEquals(1, migrated.catalog().summary(source.id)?.entries)
            assertArrayEquals(byteArrayOf(8), migrated.catalog().publishedPage(source.id, 0, 1).single().ciphertext)
            assertEquals(0, runBlocking { migrated.library().observe().first().size })
        } finally { migrated.close(); context.deleteDatabase(name) }
    }


    @Test fun realLoaderLateParseFailureDiscardsAlreadyFlushedBatch() {
        val old = publish()
        MockWebServer().use { server ->
            val playlist = "#EXTM3U\n" + (1..110).joinToString("\n") {
                "#EXTINF:-1,Channel $it\nhttps://stream.test/$it"
            } + "\n#EXT-X-ENDLIST\n"
            server.enqueue(MockResponse().setBody(playlist))
            server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/list").toString()) },
                    seal = { _, bytes -> EncryptedPayload(byteArrayOf(1), bytes.copyOf()) })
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
                    "#EXTINF:-1 group-title=\"Group\",Same\nhttps://stream.test/same?token=private"
                }
            server.enqueue(MockResponse().setBody(playlist)); server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/list").toString(), userAgent = "Luna test") },
                    // Test codec isolates the pipeline from Android Keystore; it is not production crypto.
                    seal = { _, bytes -> EncryptedPayload(byteArrayOf(1), bytes.copyOf()) })
                assertEquals(105, importer.import(source.id).entries)
            }
            assertEquals("Luna test", server.takeRequest().getHeader("User-Agent"))
            assertEquals(105, db.catalog().summary(source.id)?.entries)
            assertEquals(105, db.catalog().publishedPage(source.id, 0, 200).size)
            val payload = db.catalog().publishedPage(source.id, 104, 1).single()
            assertEquals("Same", JSONObject(payload.ciphertext.toString(Charsets.UTF_8)).getString("name"))
        }
    }

    @Test fun canceledHttpImportLeavesPreviousCatalogAndClearsRequestedGeneration() {
        val old = publish()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)); server.start()
            runBlocking {
                val importer = M3uCatalogImporter(store, ConnectionCipher(), this,
                    openConnection = { Connection(server.url("/blocked").toString()) },
                    seal = { _, bytes -> EncryptedPayload(byteArrayOf(1), bytes.copyOf()) })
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
        val json = JSONObject(CatalogPayload.entry(entry).toString(Charsets.UTF_8))
        assertEquals(1, json.getInt("version"))
        assertEquals(entry.url, json.getString("url"))
        assertEquals("secret", json.getJSONObject("headers").getString("Authorization"))
        assertEquals(3, json.getJSONObject("catchup").getInt("days"))
        assertTrue(json.isNull("tvgName"))
        val ticket = store.begin(source.id)
        assertFalse(ticket.toString().contains("private"))
        assertNotEquals(ticket.aad(0), ticket.aad(1))
        assertNotEquals(ticket.aad(0), ticket.headerAad())
    }
}
