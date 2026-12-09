package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class TmdbEnrichmentPolicyTest {
    private val item = VodItem(VodKey("a", MediaKind.MOVIE, "1"), "Provider title",
        VodMetadata(poster = "https://provider.test/a.jpg", rating = 7.0, year = 2020))
    private val raw = VodMetadata(title = "TMDB", poster = "https://image.tmdb.org/t/p/w500/a.jpg",
        backdrop = "https://image.tmdb.org/t/p/w780/b.jpg", overview = "Description", rating = 9.0, year = 2021)

    @Test fun missingOnlyPreservesProviderAndAddsAbsentFields() {
        val result = item.copy(enrichment = TmdbEnrichmentPolicy().select(item, raw))
        assertEquals(item.title, result.title)
        assertEquals(item.poster, result.poster)
        assertEquals(item.rating, result.rating)
        assertEquals(item.year, result.year)
        assertEquals(raw.backdrop, result.backdrop)
        assertEquals(raw.overview, result.overview)
    }

    @Test fun explicitPreferenceAndDisabledFieldsAreIndependent() {
        val policy = TmdbEnrichmentPolicy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PREFER,
            TmdbField.BACKDROP to TmdbFieldMode.PROVIDER))
        val selected = policy.select(item, raw)!!
        assertEquals(raw.poster, selected.poster)
        assertNull(selected.backdrop)
        assertNull(policy.copy(enabled = false).select(item, raw))
        assertFalse(policy.copy(enabled = false).needsLookup(item))
        val decoded = TmdbEnrichmentPolicy.decode(policy.encode())
        TmdbField.entries.forEach { assertEquals(policy.configuredMode(it), decoded.configuredMode(it)) }
    }

    @Test fun noRequestForFilledVisibleFieldsOrAllProviderModes() {
        val policy = TmdbEnrichmentPolicy()
        assertFalse(policy.needsLookup(item, setOf(TmdbField.POSTER, TmdbField.RATING)))
        assertTrue(policy.needsLookup(item.copy(providerMetadata = item.providerMetadata.copy(rating = 0.0)),
            setOf(TmdbField.RATING)))
        assertFalse(TmdbEnrichmentPolicy(modes = TmdbField.entries.associateWith { TmdbFieldMode.PROVIDER })
            .needsLookup(item))
    }

    @Test fun invalidArtworkIsMissingAndEpisodeAvailabilityIsNeverEnriched() {
        assertTrue(TmdbEnrichmentPolicy().needsLookup(item.copy(providerMetadata = VodMetadata(poster = "invalid")),
            setOf(TmdbField.POSTER)))
        assertFalse(TmdbEnrichmentPolicy().needsLookup(item.copy(key = VodKey("a", MediaKind.EPISODE, "1"))))
    }
}
