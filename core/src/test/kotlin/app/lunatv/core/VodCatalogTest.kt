package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class VodCatalogTest {
    @Test fun enrichmentDoesNotChangeSourceIdentityAndFallsBackForMissingFields() {
        val key = VodKey("source-a", MediaKind.MOVIE, "42")
        val item = VodItem(key, "Provider title", VodMetadata(overview = "Provider description", year = 2020),
            VodMetadata(title = "Localized title", overview = "", externalIds = ExternalMediaIds(MetadataKind.MOVIE, 12)))
        assertEquals(key, item.key)
        assertEquals("Localized title", item.title)
        assertEquals("Provider description", item.overview)
        assertEquals(2020, item.year)
        assertEquals("Provider title", item.copy(enrichment = null).title)
        assertNotEquals(key, key.copy(sourceId = "source-b"))
    }
    @Test fun onlyProviderEpisodesAreListed() {
        val series = VodKey("a", MediaKind.SERIES, "series")
        val ep = VodItem(VodKey("a", MediaKind.EPISODE, "ep"), "Episode", parentSeriesId = "series", season = 1, episode = 1)
        assertEquals(listOf(ep), availableEpisodes(series, listOf(ep, ep.copy(key = ep.key.copy(sourceId = "b"))), 1))
        assertTrue(availableEpisodes(series, listOf(ep), 2).isEmpty())
        assertTrue(availableEpisodes(series.copy(mediaId = "another"), listOf(ep), 1).isEmpty())
    }
}
