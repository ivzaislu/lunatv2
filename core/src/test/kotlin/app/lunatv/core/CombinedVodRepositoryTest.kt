package app.lunatv.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CombinedVodRepositoryTest {
    private class Part(override val sourceId: String, private val category: String,
                       private val count: Int, override val supportsTmdb: Boolean = true) : PlayableVodRepository {
        override val supportsSearch = true
        override val supportsYearFilter = true
        var pages = 0
        override suspend fun categories(kind: MediaKind) = listOf(VodCategory(category, "Drama"))
        private fun item(kind: MediaKind, index: Int) = VodItem(VodKey(sourceId, kind, index.toString()),
            "Film $index", VodMetadata(year = 2023), categoryId = category)
        override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) =
            queryPage(kind, categoryId, VodQuery(), cursor)
        override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery, cursor: PageCursor?): VodPage {
            pages++
            require(categoryId == null || categoryId == category)
            val rows = CatalogQueryPolicy.vod(List(count) { item(kind, it) }, query)
            val offset = cursor?.opaque?.toInt() ?: 0
            return VodPage(rows.drop(offset).take(1), if (offset + 1 < rows.size) PageCursor((offset + 1).toString()) else null)
        }
        override suspend fun details(key: VodKey) = item(key.kind, key.mediaId.toInt())
        override suspend fun seasons(series: VodKey) = listOf(VodSeason(1))
        override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?) = VodPage(emptyList())
        override suspend fun resolve(key: VodKey) = PlayableStream("https://example.test/$sourceId/${key.mediaId}")
    }

    @Test fun mixedCapabilitiesAreScopedToTheActualSource() {
        val a = Part("a", "1", 1)
        val b = Part("b", "2", 1, supportsTmdb = false)
        val combined = CombinedVodRepository(listOf(a, b), "revision")
        assertTrue(combined.supportsTmdb)
        assertTrue(combined.supportsTmdb(VodKey("a", MediaKind.MOVIE, "0")))
        assertFalse(combined.supportsTmdb(VodKey("b", MediaKind.MOVIE, "0")))
        assertFalse(combined.supportsTmdb(VodKey("unknown", MediaKind.MOVIE, "0")))
        assertFalse(CombinedVodRepository(listOf(b), "revision").supportsTmdb)
    }

    @Test fun mergesNamesButRetainsSourceIdentityAndPagesLazily() = runBlocking {
        val a = Part("a", "1", 2)
        val b = Part("b", "7", 1)
        val combined = CombinedVodRepository(listOf(a, b), "revision")
        val group = combined.categories(MediaKind.MOVIE).single()
        assertEquals("Drama", group.title)
        val first = combined.page(MediaKind.MOVIE, group.id, null)
        assertEquals("a", first.items.single().key.sourceId)
        assertEquals(0, b.pages)
        val second = combined.page(MediaKind.MOVIE, group.id, first.next)
        val third = combined.page(MediaKind.MOVIE, group.id, second.next)
        assertEquals("b", third.items.single().key.sourceId)
        assertEquals(first.items.single().key.mediaId, third.items.single().key.mediaId)
        assertNotEquals(first.items.single().key, third.items.single().key)
        assertNull(third.next)
        assertEquals("https://example.test/b/0", combined.resolve(third.items.single().key).url)
        assertEquals(third.items.single().key, combined.details(third.items.single().key).key)
    }

    @Test fun skipsEmptySourcesAndPreservesSearch() = runBlocking {
        val a = Part("a", "1", 0)
        val b = Part("b", "2", 2)
        val combined = CombinedVodRepository(listOf(a, b), "revision")
        val page = combined.queryPage(MediaKind.SERIES, null, VodQuery(text = "Film 1", year = 2023), null)
        assertEquals(VodKey("b", MediaKind.SERIES, "1"), page.items.single().key)
        assertNull(page.next)
        assertEquals(1, a.pages)
        assertEquals(1, b.pages)
    }
    @Test fun cachedGroupsRefreshWithoutNetworkOrChangingExistingCursorRoute() = runBlocking {
        val a = Part("a", "1", 2)
        val b = Part("b", "7", 1)
        val combined = CombinedVodRepository(listOf(a, b), "revision")
        val group = combined.replaceCategories(MediaKind.MOVIE,
            mapOf("a" to listOf(VodCategory("1", "Drama")),
                "b" to listOf(VodCategory("7", "Drama")))).single()
        val first = combined.page(MediaKind.MOVIE, group.id, null)
        combined.replaceCategories(MediaKind.MOVIE,
            mapOf("a" to listOf(VodCategory("1", "Drama")),
                "b" to listOf(VodCategory("7", "Comedy"))))
        assertEquals(listOf("Drama", "Comedy"), combined.categories(MediaKind.MOVIE).map { it.title })
        val second = combined.page(MediaKind.MOVIE, group.id, first.next)
        val third = combined.page(MediaKind.MOVIE, group.id, second.next)
        assertEquals("b", third.items.single().key.sourceId)
        assertNull(third.next)
        val newFirst = combined.page(MediaKind.MOVIE, group.id, null)
        assertEquals("a", newFirst.items.single().key.sourceId)
        assertNull(combined.page(MediaKind.MOVIE, group.id, newFirst.next).next)
    }

}
