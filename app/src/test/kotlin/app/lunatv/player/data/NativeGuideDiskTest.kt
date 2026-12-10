package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class NativeGuideDiskTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun reopenedNativeGuideNeedsNoNetworkAndRespectsCoverageGenerationShiftAndClear() {
        val dir = folder.newFolder()
        val time = 1_800_000_000_000L
        val ref = PlaylistRef("source", "generation", 0, "stable")
        val disk = NativeGuideDisk(dir) { time }
        disk.write(ref, "42", listOf(
            StalkerApi.EpgEntry("a", time, time + 3600000, "A", "Description", false),
            StalkerApi.EpgEntry("b", time + 3600000, time + 7200000, "B", null, true)
        ))
        val restored = NativeGuideDisk(dir) { time + 1000 }
        val cache = StalkerGuideCache(disk = restored) { 0L }
        val shifted = GuideWindow(time + 60000, time + 7260000)
        val schedules = cache.cached(ref, "42", shifted, 1)!!.programmes
        assertEquals(listOf("A", "B"), schedules.map { it.title })
        assertEquals(shifted.startMs, schedules.first().startMs)
        assertEquals(shifted.endMs, schedules.last().endMs)
        assertEquals("b", schedules.last().catchupId)
        assertNull(cache.cached(ref, "42", GuideWindow(time, time + 7200001), 0))
        assertNull(cache.cached(PlaylistRef("source", "changed", 0, "stable"), "42", shifted, 1))
        assertNull(cache.cached(ref, "42", shifted, 1, allowDisk = false))
        cache.trimMemory()
        assertEquals(schedules, cache.cached(ref, "42", shifted, 1)!!.programmes)
        assertNotNull(restored.read(ref, "42"))
        cache.clear("source")
        assertNull(restored.read(ref, "42"))
    }

    @Test fun parsedNativeRowsAreReusedAcrossGridAndOsdUntilExpiryOrTrim() {
        val dir = folder.newFolder()
        var now = 1_800_000_000_000L
        val start = now
        val ref = PlaylistRef("source", "generation", 0, "stable")
        NativeGuideDisk(dir) { now }.write(ref, "42", listOf(
            StalkerApi.EpgEntry("a", start, start + 3600000L, "A", null, false),
            StalkerApi.EpgEntry("b", start + 3600000L, start + 7200000L, "B", null, true)))
        val disk = NativeGuideDisk(dir) { now }
        val cache = StalkerGuideCache(disk) { 0L }
        val window = GuideWindow(start, start + 7200000L)
        assertEquals(2, cache.cached(ref, "42", window, 0)!!.programmes.size)
        assertEquals(1L, disk.readCount())
        assertEquals(2, cache.cachedNowNext(ref, "42", GuideWindow(start + 30000L, start + 7200000L), 0)!!.programmes.size)
        assertEquals(1L, disk.readCount())
        cache.trimMemory()
        assertNotNull(cache.cached(ref, "42", window, 0))
        assertEquals(2L, disk.readCount())
        now += 24L * 3600000L
        assertNull(cache.cached(ref, "42", window, 0))
    }

    @Test fun expiredNativeSnapshotIsNotReturned() {
        val dir = folder.newFolder()
        var now = 1_800_000_000_000L
        val ref = PlaylistRef("source", "generation", 0, "stable")
        val disk = NativeGuideDisk(dir) { now }
        disk.write(ref, "42", listOf(StalkerApi.EpgEntry("a", now, now + 3600000, "A", null, false)))
        assertNotNull(disk.read(ref, "42"))
        now += 24L * 3600000
        assertNull(disk.read(ref, "42"))
    }
}
