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
    @Test fun repeatedCursorAndNoProgressStop() {
        val cursor = PageCursor("next")
        val first = VodFeed().append(null, VodPage(listOf(item("a")), cursor))
        assertFalse(first.append(cursor, VodPage(listOf(item("b")), cursor)).hasMore)
        assertFalse(first.append(cursor, VodPage(listOf(item("a")), PageCursor("other"))).hasMore)
    }
}
