package app.lunatv.player.ui.guide

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuideRepositoryTest {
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
