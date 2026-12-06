package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class GuideTest {
    private val key = GuideChannelKey("source", "channel")
    private fun p(id: String, start: Long, end: Long) = GuideProgramme(key, id, start, end, id)

    @Test fun clipsFillsGapsAndResolvesOverlaps() {
        val row = GuideSchedule(key, listOf(p("a", 0, 20), p("b", 15, 30), p("c", 40, 100)))
        val cells = GuidePolicy.cells(GuideWindow(10, 60), row)
        assertEquals(listOf(10L, 20L, 30L, 40L), cells.map { it.startMs })
        assertEquals(listOf(20L, 30L, 40L, 60L), cells.map { it.endMs })
        assertEquals(listOf("a", "b", null, "c"), cells.map { it.programme?.id })
        assertEquals(50L, cells.sumOf { it.durationMs })
    }
    @Test fun halfOpenTimeAndMissingData() {
        val row = GuideSchedule(key, listOf(p("a", 10, 20), p("b", 20, 30)))
        assertEquals("b", GuidePolicy.current(row, 20)?.id)
        assertEquals("b", GuidePolicy.next(row, 19)?.id)
        assertNull(GuidePolicy.current(row, 30))
        assertNull(GuidePolicy.cells(GuideWindow(10, 60), null).single().programme)
    }
    @Test fun foreignChannelsAndDuplicateSchedulesRejected() {
        val row = GuideSchedule(key, emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            GuidePolicy.validate(listOf(key.copy(sourceId = "other")), listOf(row))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GuidePolicy.validate(listOf(key), listOf(row, row))
        }
    }
}
