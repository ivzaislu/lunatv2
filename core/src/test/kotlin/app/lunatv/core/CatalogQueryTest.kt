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
