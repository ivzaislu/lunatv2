package app.lunatv.player.ui.guide

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuideRepositoryTest {
    @Test fun archiveHeaderReusesOnlyMatchingCompletedBatch() {
        val ref = PlaylistRef("source", "generation", 0, "channel")
        val key = GuideChannelKey("source", "channel")
        val window = GuideWindow(0L, 7_200_000L)
        val schedule = GuideSchedule(key, listOf(GuideProgramme(key, "p", 10, 20, "Programme")))
        val native = GuideSchedule(key, listOf(GuideProgramme(key, "q", 10, 20, "Different")))
        assertTrue(canReuseBatchArchiveIndicators(ref, listOf(ref), window, window, schedule, schedule, true))
        assertTrue(canReuseBatchArchiveIndicators(ref, listOf(ref), window, window, null, null, true))
        assertTrue(canReuseBatchArchiveIndicators(ref, listOf(PlaylistRef("source", "generation", 0, "channel")), window, window, schedule, schedule, true))
        assertFalse(canReuseBatchArchiveIndicators(ref, listOf(ref), window, window, schedule, schedule, false))
        assertFalse(canReuseBatchArchiveIndicators(ref, emptyList(), window, window, schedule, schedule, true))
        assertFalse(canReuseBatchArchiveIndicators(ref, listOf(PlaylistRef("source", "new", 0, "channel")), window, window, schedule, schedule, true))
        assertFalse(canReuseBatchArchiveIndicators(ref, listOf(ref), GuideWindow(1L, 7_200_001L), window, schedule, schedule, true))
        assertFalse(canReuseBatchArchiveIndicators(ref, listOf(ref), window, window, native, schedule, true))
    }

    @Test fun mergingVisiblePageKeepsOverlappingRowsAndDropsOldOnes() {
        val refs = (0..3).map { PlaylistRef("source", "generation", it, "channel-$it") }
        fun schedule(i: Int, title: String): GuideSchedule {
            val key = GuideChannelKey("source", "channel-$i")
            return GuideSchedule(key, listOf(GuideProgramme(key, "p", 10, 20, title)))
        }
        val merged = mergeVisibleGuideSchedules(listOf(schedule(0, "Outside"), schedule(1, "Keep"), schedule(2, "Old")),
            listOf(schedule(2, "New"), schedule(3, "Added")), refs.drop(1))
        assertEquals(listOf("Keep", "New", "Added"), merged.map { it.programmes.single().title })
    }

    @Test fun pastProgrammeIsNotAutomaticallyReplayable() = runBlocking {
        val key = GuideChannelKey("source", "channel")
        val repository = object : GuideRepository {
            override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow) = emptyList<GuideSchedule>()
        }
        assertFalse(repository.canReplay(GuideProgramme(key, "p", 10, 20, "Programme"), 30))
    }
}
