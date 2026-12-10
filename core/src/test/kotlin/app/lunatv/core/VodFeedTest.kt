package app.lunatv.core
import org.junit.Assert.*
import org.junit.Test
class VodFeedTest {
    private fun item(id: String) = VodItem(VodKey("s", MediaKind.MOVIE, id), id)
    @Test fun appendsAndDeduplicatesAcrossPages() {
        val cursor = PageCursor("next")
        val first = VodFeed().append(null, VodPage(listOf(item("a")), cursor, 2))
        val second = first.append(cursor, VodPage(listOf(item("a"), item("b"))))
        assertEquals(listOf("a", "b"), second.items.map { it.key.mediaId })
        assertFalse(second.hasMore)
    }
    @Test fun groupedSeriesMayContinueAfterDuplicateOnlyPageButNotRepeatedCursor() {
        val cursor = PageCursor("first")
        val item = VodItem(VodKey("s", MediaKind.SERIES, "group"), "Show")
        val first = VodFeed().append(null, VodPage(listOf(item), cursor))
        val next = PageCursor("second")
        val duplicate = first.append(cursor, VodPage(listOf(item), next), allowDuplicateContinuation = true)
        assertEquals(listOf(item), duplicate.items)
        assertTrue(duplicate.hasMore)
        assertFalse(duplicate.append(next, VodPage(listOf(item), cursor), allowDuplicateContinuation = true).hasMore)
    }
    @Test fun repeatedCursorAndNoProgressStop() {
        val cursor = PageCursor("next")
        val first = VodFeed().append(null, VodPage(listOf(item("a")), cursor))
        assertFalse(first.append(cursor, VodPage(listOf(item("b")), cursor)).hasMore)
        assertFalse(first.append(cursor, VodPage(listOf(item("a")), PageCursor("other"))).hasMore)
    }
}
