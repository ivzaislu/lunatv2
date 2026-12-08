package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VodQueryCacheTest {
    @Test fun onlyIdenticalSnapshotCategoryAndQueryReuseResult() = runBlocking {
        val cache = VodQueryCache()
        val rows = (1..110).map { n ->
            VodItem(VodKey("source", MediaKind.MOVIE, n.toString()), "Film $n",
                VodMetadata(year = 2024), categoryId = if (n <= 55) "1" else "2")
        }
        val query = VodQuery(order = VodOrder.TITLE_DESC, year = 2024)
        val first = cache.rows(rows, "1", query)
        assertEquals(55, first.size)
        assertSame(first, cache.rows(rows, "1", query))
        val second = cache.rows(rows, "2", query)
        assertEquals(55, second.size)
        assertNotSame(first, second)
        assertTrue(second.all { it.categoryId == "2" })
        assertEquals("110", cache.rows(rows, null, VodQuery(text = "Film 110")).single().key.mediaId)
        val changed = rows.dropLast(1)
        assertTrue(cache.rows(changed, null, VodQuery(text = "Film 110")).isEmpty())
    }
}
