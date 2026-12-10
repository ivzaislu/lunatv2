package app.lunatv.player.data.artwork

import android.app.Application
import app.lunatv.core.ArtworkPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ArtworkDiskCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private fun key(id: String) = ArtworkPolicy.cacheKey("source", "https://provider.test/image?secret=$id", 128)

    @Test fun coldReadPreservesExpiryAndDoesNotPersistRawUrl() {
        val dir = folder.newFolder()
        var now = 1_800_000_000_000L
        val bytes = byteArrayOf(1, 2, 3, 4)
        val id = key("private")
        ArtworkDiskCache(dir, clock = { now }).write(id, true, bytes, 120_000L)
        val file = dir.resolve("live").listFiles()!!.single()
        assertEquals("$id.img", file.name)
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains("private"))
        now += 60_000
        val reopened = ArtworkDiskCache(dir, clock = { now })
        val hit = reopened.read(id, true)!!
        assertArrayEquals(bytes, hit.bytes)
        assertEquals(60_000L, hit.remainingMs)
        assertNull(reopened.read(id, false))
        now += 60_000
        assertNull(reopened.read(id, true))
        assertFalse(file.exists())
    }

    @Test fun separateQuotasKeepLiveLogoWhileEvictingVodAndRecoverOnReopen() {
        val dir = folder.newFolder()
        var now = 1_800_000_000_000L
        val bytes = ByteArray(64) { it.toByte() }
        val cache = ArtworkDiskCache(dir, logoLimit = 192L, vodLimit = 192L, clock = { now })
        val logo = key("logo")
        cache.write(logo, true, bytes, 120_000L)
        val a = key("a"); val b = key("b"); val c = key("c")
        cache.write(a, false, bytes, 120_000L)
        now += 1000
        cache.write(b, false, bytes, 120_000L)
        assertNotNull(cache.read(a, false))
        now += 1000
        cache.write(c, false, bytes, 120_000L)
        assertNull(cache.read(b, false))
        assertNotNull(cache.read(a, false))
        assertNotNull(cache.read(c, false))
        assertNotNull(cache.read(logo, true))
        assertTrue(cache.usage().bytes <= cache.usage().maxBytes)
        val reopened = ArtworkDiskCache(dir, 192L, 192L) { now }
        assertNotNull(reopened.read(logo, true))
        assertNull(reopened.read(b, false))
    }

    @Test fun badChecksumOrTruncationIsDiscardedAndReplacementWorks() {
        val dir = folder.newFolder()
        val now = 1_800_000_000_000L
        val bytes = byteArrayOf(5, 6, 7)
        val key = key("corrupt")
        val cache = ArtworkDiskCache(dir, clock = { now })
        cache.write(key, true, bytes, 60_000L)
        val file = dir.resolve("live").resolve("$key.img")
        val bad = file.readBytes()
        bad[bad.lastIndex] = (bad.last().toInt() xor 1).toByte()
        file.writeBytes(bad)
        assertNull(cache.read(key, true))
        assertFalse(file.exists())
        cache.write(key, true, bytes, 60_000L)
        file.writeBytes(byteArrayOf(1))
        assertNull(cache.read(key, true))
        cache.write(key, true, bytes, 60_000L)
        assertArrayEquals(bytes, cache.read(key, true)!!.bytes)
    }

    @Test fun zeroTtlDoesNotCreateFile() {
        val dir = folder.newFolder()
        val cache = ArtworkDiskCache(dir)
        cache.write(key("no-store"), true, byteArrayOf(1), 0L)
        assertNull(cache.read(key("no-store"), true))
        assertEquals(0L, cache.usage().bytes)
    }
}
