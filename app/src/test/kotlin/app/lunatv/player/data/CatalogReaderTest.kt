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
    private var connectionOpens = 0
    private var payloadOpens = 0

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java)
            .allowMainThreadQueries().build()
        store = CatalogStore(db)
        runBlocking {
            db.sources().insert(SourceRow.from(source))
            db.sources().insertConnection(ConnectionRow(source.id, byteArrayOf(1), byteArrayOf(2)))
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
                CatalogEntryRow(source.id, ticket.generation, start + i, byteArrayOf(3), CatalogPayload.entry(entry))
            })
        }
        store.publish(ticket, entries.size, 0, 0)
        return ticket
    }
    private fun reader() = CatalogReader(db, ConnectionCipher(),
        open = { aad, _, bytes ->
            assertTrue(aad.startsWith("catalog.v1\u0000source\u0000"))
            payloadOpens++
            bytes.copyOf() // Explicit test codec; Android Keystore is checked separately on devices.
        },
        openConnection = { connectionOpens++; Connection("https://list.test/m3u", userAgent = "Playlist UA") })

    @Test fun scansAcrossPagesAndNeverReturnsStagingMetadata() = runBlocking {
        val old = publish((0..100).map { entry(it) })
        val next = store.begin(source.id)
        store.append(next, listOf(CatalogEntryRow(source.id, next.generation, 0, byteArrayOf(3),
            CatalogPayload.entry(entry(999)))))
        val index = reader().index(CatalogSource(source.id, source.name, old.generation, 101))
        assertEquals(101, index.count)
        assertEquals("Channel 100", index.page(null, 2).single().title)
        assertTrue(index.page(null, 0).all { it.ref.generation == old.generation })
        assertEquals(listOf("Even", ""), index.groups.map { it.name })
        assertFalse(index.page(null, 0).toString().contains("private"))
        assertEquals(101, payloadOpens)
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
        assertEquals(2, connectionOpens)
        val second = reader.resolve(rows[1].ref)
        assertEquals("Entry UA", second.headers["User-Agent"])
        assertEquals(2, connectionOpens)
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

    @Test fun malformedOrUnreadablePayloadNeverLeaksExceptionOrProducesPartialIndex() = runBlocking {
        val ticket = publish(listOf(entry(0)))
        val reader = CatalogReader(db, ConnectionCipher(),
            open = { _, _, _ -> throw IllegalStateException("https://private.test/?token=secret") })
        try { reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)); fail("Unreadable") }
        catch (e: CatalogUnreadable) {
            // Coroutines can attach a recovered copy of the sanitized exception as a cause.
            // Verify the whole diagnostic, not just the outer exception.
            assertEquals("Catalog unreadable", e.message)
            assertFalse(e.stackTraceToString().contains("private.test"))
            assertFalse(e.stackTraceToString().contains("token=secret"))
            assertTrue(generateSequence<Throwable>(e) { it.cause }.all {
                it is CatalogUnreadable && it.message == "Catalog unreadable"
            })
        }
        try { reader.resolve(PlaylistRef(source.id, ticket.generation, 0, "id")); fail("Unreadable") }
        catch (e: ProviderException) {
            assertEquals(ProviderFailure.STORAGE, e.reason)
            assertFalse(e.stackTraceToString().contains("private.test"))
            assertFalse(e.stackTraceToString().contains("token=secret"))
            assertTrue(generateSequence<Throwable>(e) { it.cause }.all {
                it is ProviderException && it.reason == ProviderFailure.STORAGE
            })
        }
        val invalid = JSONObject(CatalogPayload.entry(entry(0)).toString(Charsets.UTF_8))
        invalid.getJSONObject("headers").put("Host", "other.test")
        val bad = CatalogReader(db, ConnectionCipher(), open = { _, _, _ ->
            invalid.toString().toByteArray(Charsets.UTF_8)
        })
        try { bad.index(CatalogSource(source.id, source.name, ticket.generation, 1)); fail("Invalid header") }
        catch (_: CatalogUnreadable) { }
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
