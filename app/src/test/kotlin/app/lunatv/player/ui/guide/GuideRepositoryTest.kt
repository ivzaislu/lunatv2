package app.lunatv.player.ui.guide

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuideRepositoryTest {
    @Test fun pastProgrammeIsNotAutomaticallyReplayable() = runBlocking {
        val key = GuideChannelKey("source", "channel")
        val repository = object : GuideRepository {
            override suspend fun schedules(channels: List<GuideChannelKey>, window: GuideWindow) = emptyList<GuideSchedule>()
        }
        assertFalse(repository.canReplay(GuideProgramme(key, "p", 10, 20, "Programme"), 30))
    }
}
