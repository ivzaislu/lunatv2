package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ArchiveNeighbourPolicyTest {
    private val channel = GuideChannelKey("source", "channel")
    private fun entry(id: String, start: Long, end: Long, key: GuideChannelKey = channel) =
        GuideProgramme(key, id, start, end, id)
    private val current = entry("current", 20_000, 30_000)

    @Test fun nearestUsesSameChannelAndDoesNotIncludeOverlaps() {
        val previous = entry("previous", 10_000, 20_000)
        val next = entry("next", 30_000, 40_000)
        val foreign = entry("foreign", 30_000, 31_000, GuideChannelKey("source", "other"))
        val overlap = entry("overlap", 19_000, 21_000)
        assertEquals(ArchiveNeighbours(previous, next), ArchiveNeighbourPolicy.nearest(current,
            listOf(entry("old", 0, 10_000), current, overlap, previous),
            listOf(entry("later", 40_000, 50_000), foreign, next, current)))
    }

    @Test fun unavailableNearestIsNotSkippedAndFutureIsNotMarked() {
        val previous = entry("previous", 10_000, 20_000)
        val older = entry("older", 0, 10_000)
        val next = entry("next", 30_000, 40_000)
        val nearest = ArchiveNeighbourPolicy.nearest(current, listOf(older, previous), listOf(next))
        assertEquals(ArchiveNeighbours(), ArchiveNeighbourPolicy.available(nearest, setOf("older", "next"), 35_000))
        assertEquals(ArchiveNeighbours(previous, next),
            ArchiveNeighbourPolicy.available(nearest, setOf("previous", "next"), 40_000))
    }
}
