package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class TmdbEnrichmentPolicyTest {
    private val item = VodItem(VodKey("a", MediaKind.MOVIE, "1"), "Provider title",
        VodMetadata(poster = "https://provider.test/a.jpg", rating = 7.0, year = 2020))
    private val raw = VodMetadata(title = "TMDB", poster = "https://image.tmdb.org/t/p/w500/a.jpg",
        backdrop = "https://image.tmdb.org/t/p/w780/b.jpg", overview = "Description", rating = 9.0, year = 2021)

    @Test fun confirmedImageFailureAllowsOnlyMissingArtworkAndNeverOverridesProviderMode() {
        val policy = TmdbEnrichmentPolicy(modes = TmdbField.entries.associateWith { TmdbFieldMode.PROVIDER } +
            (TmdbField.POSTER to TmdbFieldMode.MISSING))
        val failed = setOf(TmdbField.POSTER, TmdbField.RATING)
        assertFalse(policy.needsLookup(item))
        assertTrue(policy.needsLookup(item, unavailable = failed))
        val result = policy.select(item, raw, failed)!!
        assertEquals(raw.poster, result.poster)
        assertNull(result.rating)
        assertNull(policy.copy(enabled = false).select(item, raw, failed))
        val strict = policy.copy(modes = TmdbField.entries.associateWith { TmdbFieldMode.PROVIDER })
        assertNull(strict.select(item, raw, failed))
        val season = VodSeason(1, providerMetadata = item.providerMetadata)
        assertEquals(raw.poster, policy.selectSeason(season, raw, failed)?.poster)
        assertNull(strict.selectSeason(season, raw, failed))
    }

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

    @Test fun invalidArtworkIsMissingAndEpisodeFieldsAreIndependent() {
        assertTrue(TmdbEnrichmentPolicy().needsLookup(item.copy(providerMetadata = VodMetadata(poster = "invalid")),
            setOf(TmdbField.POSTER)))
        val episode = item.copy(key = VodKey("a", MediaKind.EPISODE, "1"))
        assertFalse(TmdbEnrichmentPolicy().needsLookup(episode, setOf(TmdbField.POSTER, TmdbField.BACKDROP)))
        val policy = TmdbEnrichmentPolicy(modes = mapOf(TmdbField.EPISODE_STILL to TmdbFieldMode.PREFER,
            TmdbField.TITLE to TmdbFieldMode.PREFER))
        assertEquals(raw.backdrop, policy.select(episode, raw)?.backdrop)
        assertEquals(raw.title, policy.select(episode, raw)?.title)
        assertNull(policy.select(episode, raw)?.poster)
        assertNull(policy.copy(enabled = false).select(episode, raw))
        val season = VodSeason(2, "Provider season", VodMetadata(overview = "Provider plot"))
        assertEquals(raw.title, policy.selectSeason(season, raw)?.title)
        assertNull(policy.selectSeason(season, raw)?.overview)
        assertFalse(policy.copy(enabled = false).needsSeasonLookup(season))
    }
}
