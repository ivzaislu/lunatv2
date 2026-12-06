package app.lunatv.player.data

import android.app.Application
import androidx.room.Room
import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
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
class CatalogReaderTest {
    private lateinit var db: LunaDatabase
    private lateinit var store: CatalogStore
    private val source = Source("source", "Playlist", SourceKind.M3U)
    private var payloadOpens = 0

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java)
            .allowMainThreadQueries().build()
        store = CatalogStore(db)
        runBlocking {
            db.sources().insert(SourceRow.from(source))
            db.sources().insertConnection(ConnectionRow(source.id, "https://list.test/m3u", userAgent = "Playlist UA"))
        }
    }
    @After fun close() { db.close() }

    private fun entry(i: Int, headers: Map<String, String> = emptyMap(), logo: String? = null) = M3uChannel(
        "Channel $i", "https://stream.test/$i?token=private", if (i % 2 == 0) "Even" else null,
        "id-$i", null, logo, "$i", headers, M3uCatchup("default", "https://archive.test/template", 3, null), emptyMap())

    private fun publish(entries: List<M3uChannel>): CatalogTicket {
        val ticket = store.begin(source.id)
        entries.chunked(100).forEach { batch ->
            val start = ticket.nextOrdinal
            store.append(ticket, batch.mapIndexed { i, entry ->
                CatalogPayload.entry(ticket, start + i, entry) { _, bytes -> EncryptedPayload(byteArrayOf(3), bytes.copyOf()) }
            })
        }
        store.publish(ticket, entries.size, 0, 0)
        return ticket
    }
    private fun reader() = CatalogReader(db, ConnectionCipher(),
        open = { aad, _, bytes ->
            assertTrue(aad.startsWith("catalog.auth.v4\u0000source\u0000"))
            payloadOpens++
            bytes.copyOf() // Explicit test codec; Android Keystore is checked separately on devices.
        })

    @Test fun scansAcrossPagesAndNeverReturnsStagingMetadata() = runBlocking {
        val old = publish((0..100).map { entry(it) })
        val next = store.begin(source.id)
        store.append(next, listOf(CatalogPayload.entry(next, 0, entry(999)) { _, _ -> error("No credentials") }))
        val index = reader().index(CatalogSource(source.id, source.name, old.generation, 101))
        assertEquals(101, index.count)
        assertEquals("Channel 100", index.page(null, 2).single().title)
        assertTrue(index.page(null, 0).all { it.ref.generation == old.generation })
        assertEquals(listOf("Even", ""), index.groups.map { it.name })
        assertFalse(index.page(null, 0).toString().contains("private"))
        assertEquals(0, payloadOpens)
    }

    @Test fun resolvesFreshPayloadAndPreservesEntryHeadersWithUserAgentPrecedence() = runBlocking {
        val ticket = publish(listOf(entry(0, mapOf("Authorization" to "Bearer private", "Cookie" to "session=value")),
            entry(1, mapOf("User-Agent" to "Entry UA", "Referer" to "https://referer.test/"))))
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val before = payloadOpens
        val first = reader.resolve(rows[0].ref)
        assertEquals("https://stream.test/0?token=private", first.url)
        assertEquals("Bearer private", first.headers["Authorization"])
        assertEquals("Playlist UA", first.headers["User-Agent"])
        reader.resolve(rows[0].ref)
        assertEquals(before + 2, payloadOpens)
        val second = reader.resolve(rows[1].ref)
        assertEquals("Entry UA", second.headers["User-Agent"])
        assertEquals(before + 2, payloadOpens)
    }

    @Test fun logoIsReadOnDemandAndOldGenerationCannotResolveIt() = runBlocking {
        val ticket = publish(listOf(entry(0, logo = "https://img.test/logo.png?token=private")))
        val reader = reader()
        val row = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        assertFalse(row.toString().contains("private"))
        assertEquals("https://img.test/logo.png?token=private", reader.logo(row.ref))
        publish(listOf(entry(1, logo = "https://img.test/other.png")))
        assertNull(reader.logo(row.ref))
    }

    @Test fun disabledLiveUnselectedAndSupersededReferencesCannotPlayAnotherEntry() = runBlocking {
        val ticket = publish(listOf(entry(0)))
        val reader = reader()
        val old = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single().ref
        db.sources().setEnabled(source.id, false)
        try { reader.resolve(old); fail("Disabled source must be rejected") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        db.sources().update(SourceRow.from(source.copy(loadLive = false)))
        try { reader.resolve(old); fail("Live selection is required") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        db.sources().update(SourceRow.from(source))
        publish(listOf(entry(999)))
        try { reader.resolve(old); fail("Old ordinal must never target a new generation") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        try { reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)); fail("Old index") }
        catch (_: CatalogChanged) { }
    }

    @Test fun indexNeverDecryptsAndFailedAuthResolutionDoesNotLeakSecrets() = runBlocking {
        val ticket = publish(listOf(entry(0, mapOf("Authorization" to "Bearer private"))))
        val reader = CatalogReader(db, ConnectionCipher(), open = { _, _, _ ->
            throw IllegalStateException("https://private.test/?token=secret")
        })
        val index = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1))
        assertEquals(1, index.count)
        try { reader.resolve(index.page(null, 0).single().ref); fail("Unreadable auth") }
        catch (e: ProviderException) {
            assertEquals(ProviderFailure.STORAGE, e.reason)
            assertFalse(e.stackTraceToString().contains("private.test"))
            assertFalse(e.stackTraceToString().contains("token=secret"))
        }
        val invalid = publish(listOf(entry(1, mapOf("Host" to "other.test"))))
        val ref = reader.index(CatalogSource(source.id, source.name, invalid.generation, 1)).page(null, 0).single().ref
        try { reader.resolve(ref); fail("Invalid header") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.STORAGE, e.reason) }
    }

    @Test fun availableSourcesRespectEnabledKindAndLiveFlags() = runBlocking {
        publish(listOf(entry(0)))
        val reader = reader()
        assertEquals(source.id, reader.sources.first().single().sourceId)
        db.sources().setEnabled(source.id, false)
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(loadLive = false)))
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.XTREAM)))
        assertTrue(reader.sources.first().isEmpty())
    }

}
