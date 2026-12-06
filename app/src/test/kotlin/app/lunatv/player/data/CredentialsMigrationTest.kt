package app.lunatv.player.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class CredentialsMigrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun legacy(name: String): SupportSQLiteOpenHelper {
        val schema = javaClass.classLoader!!.getResourceAsStream(
            "app.lunatv.player.data.LunaDatabase/4.json")!!.bufferedReader().use { JSONObject(it.readText()) }
            .getJSONObject("database")
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        repeat(entities.length()) { i ->
                            val entity = entities.getJSONObject(i)
                            db.execSQL(entity.getString("createSql").replace(
                                "${'$'}{TABLE_NAME}", entity.getString("tableName")))
                        }
                        val setup = schema.getJSONArray("setupQueries")
                        repeat(setup.length()) { db.execSQL(setup.getString(it)) }
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build())
    }
    private fun seedSource(db: SupportSQLiteDatabase, id: String, payload: ByteArray? = null) {
        db.execSQL("INSERT INTO sources VALUES (?, ?, ?, 1, 1, 1, 1)", arrayOf(id, "Playlist", "M3U"))
        db.execSQL("""INSERT INTO connections
            (sourceId, endpoint, userAgent, epgUrl, liveFormat, epgShiftMinutes, nonce, ciphertext, revision)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf(id, "https://list.test/m3u", "UA", "", "AUTO", 0,
                if (payload == null) null else byteArrayOf(1), payload, "revision"))
    }

    @Test fun v4ConversionPreservesSourcesCatalogAndLibraryWhileEncryptingOnlyTwoFields() = runBlocking {
        val name = "credentials-migration.db"
        context.deleteDatabase(name)
        val old = legacy(name)
        val secrets = JSONObject().apply {
            put("username", "login"); put("password", "password"); put("mac", "mac")
            put("portalKey", "portal"); put("serial", "serial"); put("deviceId", "device")
            put("deviceId2", "device2"); put("signature", "signature")
        }.toString().toByteArray(Charsets.UTF_8)
        seedSource(old.writableDatabase, "source", secrets)
        seedSource(old.writableDatabase, "portal-only", JSONObject().put("portalKey", "key")
            .toString().toByteArray(Charsets.UTF_8))
        old.writableDatabase.execSQL("""INSERT INTO catalog_runs
            (sourceId, publishedGeneration, entries, skipped, unsupported) VALUES ('source', 'gen', 65, 0, 0)""")
        repeat(65) { ordinal ->
            old.writableDatabase.execSQL("""INSERT INTO catalog_entries
                (sourceId, generation, ordinal, title, streamKey, url, headersJson, attributesJson, authNonce, authCiphertext)
                VALUES ('source', 'gen', ?, 'Channel', ?, 'https://stream.test/live', '{}', '{}', ?, ?)""",
                arrayOf(ordinal, "key-$ordinal", byteArrayOf(1),
                    JSONObject(mapOf("Authorization" to "Bearer old", "Cookie" to "session=value"))
                        .toString().toByteArray(Charsets.UTF_8)))
        }
        old.writableDatabase.execSQL("""INSERT INTO library_entries
            (sourceId, kind, mediaKey, mediaId, title, positionMs, completed, favoriteAt, watchedAt)
            VALUES ('source', 'LIVE', 'key', 'media', 'Favorite', 123, 0, 100, 200)""")
        old.close()

        var encrypted = 0
        val cipher = ConnectionCipher(
            encryptPayload = { _, bytes ->
                assertEquals(setOf("username", "password"), JSONObject(bytes.toString(Charsets.UTF_8))
                    .keys().asSequence().toSet())
                encrypted++
                EncryptedPayload(byteArrayOf(2), bytes.copyOf())
            },
            decryptPayload = { _, _, bytes -> bytes.copyOf() })
        val migrated = Room.databaseBuilder(context, LunaDatabase::class.java, name)
            .addMigrations(CredentialsMigration.fromV4(cipher)).allowMainThreadQueries().build()
        try {
            assertEquals(5, migrated.openHelper.writableDatabase.version) // Room validates generated v5 SQL.
            val saved = migrated.sources().connection("source")!!
            assertEquals("revision", saved.revision)
            assertEquals("mac", saved.mac); assertEquals("portal", saved.portalKey)
            assertEquals("serial", saved.serial); assertEquals("device", saved.deviceId)
            assertEquals("device2", saved.deviceId2); assertEquals("signature", saved.signature)
            val restored = cipher.open(saved)
            assertEquals("login", restored.username); assertEquals("password", restored.password)
            val portal = migrated.sources().connection("portal-only")!!
            assertEquals("key", portal.portalKey); assertNull(portal.ciphertext); assertNull(portal.nonce)
            assertEquals(1, encrypted)
            val row = migrated.catalog().publishedEntry("source", "gen", 0)!!
            assertNull(row.authNonce); assertNull(row.authCiphertext)
            assertEquals("Bearer old", JSONObject(row.headersJson).getString("Authorization"))
            assertTrue(migrated.catalog().publishedPage("source", 0, 100).all { it.authCiphertext == null && it.authNonce == null })
            val reader = CatalogReader(migrated)
            val ref = reader.index(CatalogSource("source", "Playlist", "gen", 65)).page(null, 0).first().ref
            assertEquals("session=value", reader.resolve(ref).headers["Cookie"])
            assertEquals(100L, migrated.library().get("source", "LIVE", "key")?.favoriteAt)
            assertEquals(200L, migrated.library().get("source", "LIVE", "key")?.watchedAt)
        } finally { migrated.close(); context.deleteDatabase(name) }
    }

    @Test fun ordinaryV4DataMigratesWithoutAnyKeystoreOperation() {
        val name = "credentials-none.db"
        context.deleteDatabase(name)
        val old = legacy(name)
        seedSource(old.writableDatabase, "source")
        old.close()
        val cipher = ConnectionCipher(
            encryptPayload = { _, _ -> error("No login/password") },
            decryptPayload = { _, _, _ -> error("No encrypted data") })
        val db = Room.databaseBuilder(context, LunaDatabase::class.java, name)
            .addMigrations(CredentialsMigration.fromV4(cipher)).allowMainThreadQueries().build()
        try { assertEquals(5, db.openHelper.writableDatabase.version) }
        finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun unreadableLegacyCiphertextFailsMigrationWithoutDroppingData() {
        val name = "credentials-broken.db"
        context.deleteDatabase(name)
        val old = legacy(name)
        seedSource(old.writableDatabase, "source", byteArrayOf(1, 2, 3))
        old.close()
        val cipher = ConnectionCipher(decryptPayload = { _, _, _ -> throw IllegalStateException("Credentials unavailable") })
        val db = Room.databaseBuilder(context, LunaDatabase::class.java, name)
            .addMigrations(CredentialsMigration.fromV4(cipher)).allowMainThreadQueries().build()
        try { assertThrows(Exception::class.java) { db.openHelper.writableDatabase } }
        finally { db.close() }
        val untouched = legacy(name)
        try {
            assertEquals(4, untouched.writableDatabase.version)
            untouched.writableDatabase.query("SELECT ciphertext FROM connections WHERE sourceId = 'source'").use {
                assertTrue(it.moveToFirst()); assertArrayEquals(byteArrayOf(1, 2, 3), it.getBlob(0))
            }
        } finally { untouched.close(); context.deleteDatabase(name) }
    }
}
