package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class CatalogQueryTest {
    @Test fun channelQueryIsCaseInsensitiveAndMatchesNumber() {
        val index = PlaylistIndex.build("a", "g", (0..100).map {
            PlaylistSeed(it, if (it == 100) "НОВОСТИ" else "Other $it", null, "$it", null, "key$it")
        })
        val rows = index.filtered(null, CatalogQuery("новости"))
        assertEquals(100, rows.single().ref.ordinal)
        assertEquals(100, index.filtered(null, CatalogQuery("100")).single().ref.ordinal)
        assertEquals(101, index.filtered(null, CatalogQuery()).size)
    }

    @Test fun channelSortPreservesEqualTitleOrderAndNumberMatches() {
        val rows = PlaylistIndex.build("s", "g", listOf(
            PlaylistSeed(0, " Zebra ", "A", "100", "a", "1"),
            PlaylistSeed(1, "alpha", "A", "20", "b", "2"),
            PlaylistSeed(2, " ALPHA ", "A", "30", "c", "3"))).snapshotRows()
        assertSame(rows, CatalogQueryPolicy.channels(rows, CatalogQuery("   ")))
        assertEquals(listOf(1, 2, 0), CatalogQueryPolicy.channels(rows, CatalogQuery(order = CatalogOrder.TITLE_ASC)).map { it.ref.ordinal })
        assertEquals(listOf(0, 1, 2), CatalogQueryPolicy.channels(rows, CatalogQuery(order = CatalogOrder.TITLE_DESC)).map { it.ref.ordinal })
        assertEquals(listOf(0), CatalogQueryPolicy.channels(rows, CatalogQuery("100", CatalogOrder.TITLE_ASC)).map { it.ref.ordinal })
    }

    @Test fun vodDefaultQueryReusesRowsAndTitleSortPreservesTieOrder() {
        val rows = listOf(
            VodItem(VodKey("a", MediaKind.MOVIE, "1"), "Zebra"),
            VodItem(VodKey("a", MediaKind.MOVIE, "2"), " alpha "),
            VodItem(VodKey("a", MediaKind.MOVIE, "3"), "ALPHA",
                VodMetadata(year = 2020, originalTitle = "Original")))
        assertSame(rows, CatalogQueryPolicy.vod(rows, VodQuery("  ")))
        assertEquals(listOf("2", "3", "1"), CatalogQueryPolicy.vod(rows, VodQuery(order = VodOrder.TITLE_ASC)).map { it.key.mediaId })
        assertEquals(listOf("1", "2", "3"), CatalogQueryPolicy.vod(rows, VodQuery(order = VodOrder.TITLE_DESC)).map { it.key.mediaId })
        assertEquals(listOf("3"), CatalogQueryPolicy.vod(rows, VodQuery("original", VodOrder.TITLE_ASC, 2020)).map { it.key.mediaId })
    }

    @Test fun vodSearchMatchesOriginalTitleAndYearBeforePagination() {
        val rows = listOf(
            VodItem(VodKey("a", MediaKind.MOVIE, "1"), "Z", VodMetadata(year = 2020, originalTitle = "Original")),
            VodItem(VodKey("a", MediaKind.MOVIE, "2"), "A", VodMetadata(year = 2025, rating = 9.0)),
            VodItem(VodKey("a", MediaKind.MOVIE, "3"), "B"))
        assertEquals("1", CatalogQueryPolicy.vod(rows, VodQuery(" original ", year = 2020)).single().key.mediaId)
        assertEquals(listOf("2", "3", "1"), CatalogQueryPolicy.vod(rows, VodQuery(order = VodOrder.TITLE_ASC)).map { it.key.mediaId })
        assertEquals(listOf("2", "1", "3"), CatalogQueryPolicy.vod(rows, VodQuery(order = VodOrder.YEAR_DESC)).map { it.key.mediaId })
        assertEquals("2", CatalogQueryPolicy.vod(rows, VodQuery(order = VodOrder.RATING_DESC)).first().key.mediaId)
        assertEquals(listOf("1", "2", "3"), CatalogQueryPolicy.vod(rows, VodQuery()).map { it.key.mediaId })
    }
}
