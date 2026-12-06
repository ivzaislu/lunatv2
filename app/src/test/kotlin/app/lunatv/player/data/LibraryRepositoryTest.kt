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
    @Test fun flagsAreIndependentAndDeletingSourceCascades() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java).build()
        try {
            val source = Source("source", "Source", SourceKind.M3U)
            db.sources().insert(SourceRow.from(source))
            val key = LibraryKey("source", MediaKind.LIVE, "channel")
            val item = LibraryItem(key, "Title")
            // Test codec only: real encryption is handled by ConnectionCipher on devices.
            val repository = LibraryRepository(db, ConnectionCipher(),
                seal = { _, bytes -> EncryptedPayload(byteArrayOf(1), bytes.copyOf()) },
                open = { _, _, bytes -> bytes.copyOf() }, now = { 100L })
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
}
