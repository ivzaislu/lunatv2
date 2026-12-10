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

    @Test fun vodIsNeverPersistedAndLegacyCleanupPreservesPicons() {
        val dir = folder.newFolder()
        val bytes = ByteArray(64) { it.toByte() }
        val cache = ArtworkDiskCache(dir, logoLimit = 192L)
        val logo = key("logo")
        val poster = key("poster")
        cache.write(logo, true, bytes, 120_000L)
        cache.write(poster, false, bytes, 120_000L)
        assertFalse(dir.resolve("vod").exists())
        val legacy = dir.resolve("vod").apply { mkdirs() }
        for (suffix in listOf(".img", ".img.new", ".img.bak"))
            legacy.resolve(poster + suffix).writeBytes(bytes)
        val unrelated = legacy.resolve("other.txt").apply { writeText("keep") }
        assertNull(cache.read(poster, false))
        cache.clearLegacyVod()
        cache.clearLegacyVod()
        assertEquals(listOf("other.txt"), legacy.listFiles()!!.map { it.name })
        assertTrue(unrelated.exists())
        assertArrayEquals(bytes, ArtworkDiskCache(dir).read(logo, true)!!.bytes)
        assertEquals(192L, cache.usage().maxBytes)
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
