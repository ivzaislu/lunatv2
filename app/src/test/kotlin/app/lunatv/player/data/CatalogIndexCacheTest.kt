package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class CatalogIndexCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private fun index(source: CatalogSource) = PlaylistIndex.build(source.sourceId, source.generation, List(source.entries) {
        PlaylistSeed(it, "Channel $it", if (it % 2 == 0) "DE • News" else "TR • TV",
            it.toString(), if (it < 2) "duplicate" else "id-$it", "stream-$it")
    })

    @Test fun diskRestorePreservesRowsGroupsAndIdentitiesAndRamHits() = runBlocking {
        val dir = folder.newFolder()
        val source = CatalogSource("source", "TV", "g1", 125)
        val firstCache = CatalogIndexCache(dir)
        val original = firstCache.get(source) { index(source) }
        assertSame(original, firstCache.get(source) { error("must use RAM") })
        assertEquals(1L, firstCache.stats().ramHits)
        assertEquals(1L, firstCache.stats().builds)
        val reopened = CatalogIndexCache(dir)
        val restored = reopened.get(source) { error("must restore disk snapshot") }
        assertEquals(original.count, restored.count)
        assertEquals(original.groups.map { Triple(it.id, it.name, it.count) },
            restored.groups.map { Triple(it.id, it.name, it.count) })
        assertEquals(original.snapshotRows().map { listOf(it.ref.stableId, it.ref.ordinal, it.title, it.number, it.groupId) },
            restored.snapshotRows().map { listOf(it.ref.stableId, it.ref.ordinal, it.title, it.number, it.groupId) })
        assertEquals(1L, reopened.stats().diskHits)
        assertEquals(0L, reopened.stats().builds)
    }

    @Test fun generationMismatchAndCorruptFileRebuildFromAuthoritativeData() = runBlocking {
        val dir = folder.newFolder()
        val first = CatalogSource("source", "TV", "g1", 4)
        CatalogIndexCache(dir).get(first) { index(first) }
        val changed = first.copy(generation = "g2")
        val second = CatalogIndexCache(dir)
        assertEquals("g2", second.get(changed) { index(changed) }.generation)
        assertEquals(1L, second.stats().builds)
        val file = dir.listFiles()!!.single { it.name.endsWith(".idx") }
        val raw = file.readBytes()
        raw[raw.lastIndex] = (raw.last().toInt() xor 1).toByte()
        file.writeBytes(raw)
        val third = CatalogIndexCache(dir)
        assertEquals(4, third.get(changed) { index(changed) }.count)
        assertEquals(0L, third.stats().diskHits)
        assertEquals(1L, third.stats().builds)
        third.trim(emptySet())
        assertFalse(file.exists())
    }

    @Test fun readyIndexDoesNotWaitBehindAnotherSourcesColdBuild() = runBlocking {
        val cache = CatalogIndexCache(null)
        val ready = CatalogSource("ready", "TV", "g", 8)
        val cold = CatalogSource("cold", "TV", "g", 8)
        val saved = cache.get(ready) { index(ready) }
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val pending = async {
            cache.get(cold) {
                started.complete(Unit)
                release.await()
                index(cold)
            }
        }
        try {
            started.await()
            kotlinx.coroutines.withTimeout(1000L) {
                assertSame(saved, cache.get(ready) { error("must use RAM") })
            }
        } finally { release.complete(Unit); pending.await() }
        assertEquals(2L, cache.stats().builds)
    }

    @Test fun concurrentRequestsShareOneBuildAndTrimDropsRamOnly() = runBlocking {
        val dir = folder.newFolder()
        val source = CatalogSource("source", "TV", "g1", 8)
        val cache = CatalogIndexCache(dir)
        val results = List(3) { async { cache.get(source) { index(source) } } }.awaitAll()
        results.forEach { assertSame(results.first(), it) }
        assertEquals(1L, cache.stats().builds)
        cache.trim()
        assertEquals(8, cache.get(source) { error("disk should remain") }.count)
        assertEquals(1L, cache.stats().diskHits)
    }
}
