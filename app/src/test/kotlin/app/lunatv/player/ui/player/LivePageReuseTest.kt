package app.lunatv.player.ui.player

import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideProgramme
import app.lunatv.core.GuideSchedule
import app.lunatv.core.PlaylistRef
import org.junit.Assert.*
import org.junit.Test

class LivePageReuseTest {
    private fun ref(i: Int, generation: String = "g") = PlaylistRef("source", generation, i, "id-$i")
    private fun schedule(ref: PlaylistRef): GuideSchedule {
        val key = GuideChannelKey(ref.sourceId, ref.stableId)
        return GuideSchedule(key, listOf(GuideProgramme(key, "programme", 1000, 2000, "Title")))
    }

    @Test fun overlappingPageReadsOnlyMissingRefsAndKeepsAtMostFiftyRows() {
        val first = (0 until 50).map { ref(it) }
        val second = (25 until 75).map { ref(it) }
        val retained = retainLivePage(first.associateWith(::schedule), second)
        assertEquals(25, retained.size)
        val missing = missingLivePageRefs(second, retained, 0)
        assertEquals((50 until 75).map { ref(it) }, missing)
        assertEquals(50, mergeLivePage(retained, second, missing.map(::schedule)).size)
    }

    @Test fun newGenerationOrMissingScheduleIsNotReused() {
        val old = ref(0)
        val empty = ref(1)
        val previous = mapOf(old to schedule(old), empty to GuideSchedule(GuideChannelKey(empty.sourceId, empty.stableId), emptyList()))
        assertTrue(retainLivePage(previous, listOf(ref(0, "new"), empty)).isEmpty())
    }

    @Test fun visibleMissingRowsAreFirstAndUnrequestedResultsAreDropped() {
        val refs = (0 until 5).map { ref(it) }
        assertEquals(listOf(ref(3), ref(4), ref(0), ref(1), ref(2)), missingLivePageRefs(refs, emptyMap(), 3))
        val merged = mergeLivePage(mapOf(ref(8) to schedule(ref(8))), refs, listOf(schedule(ref(0)), schedule(ref(9))))
        assertEquals(setOf(ref(0)), merged.keys)
    }
}
