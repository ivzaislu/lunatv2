package app.lunatv.player.ui.vod

import app.lunatv.core.*
import org.junit.Assert.*
import org.junit.Test

class VodArtworkWindowTest {
    @Test fun providerPosterDoesNotWaitForUnrelatedMetadataUnlessTmdbIsPreferred() {
        val url = "https://example.test/poster.png"
        val prefer = TmdbEnrichmentPolicy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PREFER))
        assertTrue(canShowProviderPoster(true, false, prefer, url))
        assertTrue(canShowProviderPoster(true, true, TmdbEnrichmentPolicy(), url))
        assertTrue(canShowProviderPoster(true, true, prefer.copy(enabled = false), url))
        assertFalse(canShowProviderPoster(true, true, prefer, url))
        assertFalse(canShowProviderPoster(false, false, prefer, url))
        assertFalse(canShowProviderPoster(true, false, prefer, null))
        assertFalse(canShowProviderPoster(true, false, prefer, "not a URL"))
    }

    private val rows = List(100) { i -> VodItem(VodKey("source", MediaKind.MOVIE, i.toString()), "Film $i") }

    @Test fun visibleMissingPostersHavePriorityOverOptionalMetadataAndAdjacentRows() {
        val order = vodMetadataOrder(100, 10) { it == 8 || it == 12 || it == 17 }
        assertEquals(setOf(8, 12), order.take(2).toSet())
        assertEquals((7..13).toSet(), order.take(7).toSet())
        assertEquals((0..20).toSet(), order.toSet())
        assertEquals(listOf(17, 3), vodAdjacentPosterIndices(100, 10))
        assertEquals(listOf(7), vodAdjacentPosterIndices(100, 0))
        assertEquals(listOf(15, 6), vodAdjacentPosterIndices(16, 13))
        assertTrue(vodAdjacentPosterIndices(0, 0).isEmpty())
    }

    @Test fun preparationStartsWithFocusAndNeighborsAndStaysWithinThreeRows() {
        val indices = vodPreparationIndices(100, 10)
        assertEquals(listOf(10, 11, 9, 17, 3), indices.take(5))
        assertEquals((0..20).toSet(), indices.toSet())
        assertEquals(21, indices.size)
        assertEquals((7..13).toList(), vodInitialRowIndices(100, 10))
        assertEquals(listOf(14, 15), vodInitialRowIndices(16, 15))
        assertTrue(vodPreparationIndices(0, 0).isEmpty())
        assertTrue(vodPreparationIndices(16, 15).all { it in 0..15 })
        assertTrue(vodPreparationIndices(100, 6).contains(7))
    }

    @Test fun onlyVisibleRowsAndFocusedFirstWithinBound() {
        val window = visibleVodArtworkRows(rows, (20..59).map { it to vodGridKey(rows[it].key) }, rows[58].key)
        assertEquals(32, window.size)
        assertEquals(rows[58].key, window.first().key)
        assertTrue(window.all { it.key.mediaId.toInt() in 20..59 })
        assertEquals(32, window.distinctBy { it.key }.size)
    }

    @Test fun posterRowUsesWidthRatherThanStretchingWithExtraScreenHeight() {
        val width = 914f
        val expected = ((width - 8f - 6f * 8f) / 7f - 10f) * 1.5f + 34f
        assertEquals(expected, vodPosterRowHeight(width, 448f, 8f), 0.01f)
        assertEquals(expected, vodPosterRowHeight(width, 530f, 8f), 0.01f)
        assertEquals(156f, vodPosterRowHeight(width, 300f, 8f), 0.01f)
        assertEquals(0f, vodPosterRowHeight(width, 0f, 8f), 0.01f)
    }

    @Test fun seriesActionsAndSeasonsShareOriginAndEpisodesFit() {
        for (height in listOf(150f, 180f, 205f, 236f, 270f, 400f)) {
            val layout = vodSeriesActionLayout(height)
            assertTrue(layout.top in 0f..56f)
            assertTrue(layout.episodeWidth in 10f..150f)
            assertTrue(layout.top + 102f + (layout.episodeWidth - 10f) * 9f / 16f <= height + 0.01f)
        }
        assertEquals(56f, vodSeriesActionLayout(270f).top, 0.01f)
        assertEquals(150f, vodSeriesActionLayout(270f).episodeWidth, 0.01f)
        assertEquals(25f, vodSeriesActionLayout(205f).top, 0.01f)
    }

    @Test fun nextRowPeekIsSmallAndUsesOnlySurplusHeight() {
        val row = vodPosterRowHeight(914f, 530f, 8f)
        assertEquals(28f, vodNextRowPeekHeight(530f, row, 8f), 0.01f)
        assertEquals(14f, vodNextRowPeekHeight(442f, 210f, 8f), 0.01f)
        assertEquals(0f, vodNextRowPeekHeight(432f, 210f, 8f), 0.01f)
        assertEquals(0f, vodNextRowPeekHeight(300f, 156f, 8f), 0.01f)
    }

    @Test fun nextRowPreviewNeverContainsPreviousRowOrCurrentRow() {
        assertEquals(rows.subList(7, 14), vodNextRowItems(rows, 0))
        assertEquals(rows.subList(14, 21), vodNextRowItems(rows, 13))
        assertEquals(rows.subList(98, 100), vodNextRowItems(rows, 91))
        assertTrue(vodNextRowItems(rows, 98).isEmpty())
        assertTrue(vodNextRowItems(rows, -1).isEmpty())
        val visible = (7..13).map { it to vodGridKey(rows[it].key) }
        val window = visibleVodArtworkRows(rows, visible, rows[10].key, true)
        assertEquals(rows[10], window.first())
        assertEquals((7..20).toSet(), window.map { it.key.mediaId.toInt() }.toSet())
    }

    @Test fun movingOntoLeftmostPosterDoesNotOpenCategoriesOnRelease() {
        val gesture = VodDirectionPress()
        val left = 21
        gesture.down(rows[1].key, left, 100L, 0, false)
        assertFalse(gesture.up(rows[0].key, left, 100L, false))
        gesture.down(rows[0].key, left, 200L, 0, true)
        assertTrue(gesture.up(rows[0].key, left, 200L, false))
        assertFalse(gesture.up(rows[0].key, left, 200L, false))
    }

    @Test fun repeatedAndCanceledEdgePressesCannotTriggerExtraNavigation() {
        val gesture = VodDirectionPress()
        val left = 21
        gesture.down(rows[1].key, left, 100L, 0, false)
        gesture.down(rows[0].key, left, 100L, 1, true)
        assertFalse(gesture.up(rows[0].key, left, 100L, false))
        gesture.down(rows[0].key, left, 200L, 0, true)
        gesture.down(rows[0].key, left, 200L, 1, true)
        assertFalse(gesture.up(rows[0].key, left, 200L, true))
        gesture.down(rows[0].key, left, 300L, 0, true)
        assertFalse(gesture.up(rows[7].key, left, 300L, false))
        gesture.down(rows[0].key, left, 400L, 0, true)
        assertFalse(gesture.up(rows[0].key, left, 401L, false))
    }

    @Test fun verticalNavigationKeepsColumnAndHandlesPartialRows() {
        assertEquals(10, vodVerticalTarget(3, 21, true, false))
        assertEquals(3, vodVerticalTarget(10, 21, false, false))
        assertNull(vodVerticalTarget(3, 21, false, false))
        assertEquals(14, vodVerticalTarget(13, 15, true, false))
        assertNull(vodVerticalTarget(14, 15, true, false))
        assertEquals(14, vodVerticalTarget(10, 14, true, true))
    }

    @Test fun rightFromSeventhCardMovesToNextRowOrWaitsForNextPage() {
        assertNull(vodRightWrap(5, 14, false))
        assertEquals(7, vodRightWrap(6, 14, false))
        assertEquals(14, vodRightWrap(13, 15, false))
        assertNull(vodRightWrap(13, 14, false))
        assertEquals(14, vodRightWrap(13, 14, true))
        assertNull(vodRightWrap(14, 15, true))
        assertNull(vodRightWrap(-1, 15, true))
    }

    @Test fun rowStartAlignsEveryColumnIncludingIncompleteLastRow() {
        assertEquals(-1, vodRowStart(-1))
        assertEquals(0, vodRowStart(0))
        assertEquals(0, vodRowStart(6))
        assertEquals(7, vodRowStart(7))
        assertEquals(7, vodRowStart(13))
        assertEquals(14, vodRowStart(15))
    }

    @Test fun completeGridCardDoesNotRequestMissingPreviewText() {
        val row = rows[0].copy(providerMetadata = VodMetadata(
            poster = "https://example.test/poster.png", rating = 7.5))
        assertTrue(needsVodPreviewDetails(row))
        assertFalse(needsVodGridDetails(row, null, true))
        assertFalse(needsVodGridDetails(row, TmdbEnrichmentPolicy(), true))
        val preferPoster = TmdbEnrichmentPolicy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PREFER))
        assertTrue(needsVodGridDetails(row, preferPoster, true))
        assertTrue(needsVodGridDetails(row, TmdbEnrichmentPolicy(), true, setOf(TmdbField.POSTER)))
        assertFalse(needsVodGridDetails(row, preferPoster.copy(enabled = false), true))
        val withoutRating = row.copy(providerMetadata = row.providerMetadata.copy(rating = null))
        assertFalse(needsVodGridDetails(withoutRating, TmdbEnrichmentPolicy(), false))
        assertTrue(needsVodGridDetails(withoutRating, TmdbEnrichmentPolicy(), true))
        val withoutPoster = row.copy(providerMetadata = row.providerMetadata.copy(poster = null))
        assertTrue(needsVodGridDetails(withoutPoster, null, false))
    }

    @Test fun onlyIncompletePreviewRequiresProviderDetails() {
        val complete = rows[0].copy(providerMetadata = VodMetadata(overview = "Plot", year = 2023,
            runtimeMinutes = 100, rating = 8.0, genres = listOf("Drama"), cast = listOf("Actor"),
            directors = listOf("Director"), backdrop = "https://example.test/back.jpg"))
        assertFalse(needsVodPreviewDetails(complete))
        assertTrue(needsVodPreviewDetails(complete.copy(providerMetadata = complete.providerMetadata.copy(directors = emptyList()))))
        assertFalse(needsVodPreviewDetails(rows[0].copy(enrichment = complete.providerMetadata)))
        assertEquals(7, VOD_POSTER_COLUMNS)
    }

    @Test fun sameMediaIdFromDifferentSourcesHasDifferentGridKey() {
        val first = rows[0]
        val second = first.copy(key = first.key.copy(sourceId = "other"))
        assertNotEquals(vodGridKey(first.key), vodGridKey(second.key))
        assertEquals(listOf(first, second), visibleVodArtworkRows(listOf(first, second),
            listOf(0 to vodGridKey(first.key), 1 to vodGridKey(second.key)), null))
    }

    @Test fun invalidStaleAndDuplicateLayoutEntriesAreIgnored() {
        val window = visibleVodArtworkRows(rows,
            listOf(-1 to "0", 2 to "wrong", 4 to vodGridKey(rows[4].key), 4 to vodGridKey(rows[4].key), 99 to vodGridKey(rows[99].key), 100 to "100"), rows[2].key)
        assertEquals(listOf(rows[4], rows[99]), window)
        assertTrue(visibleVodArtworkRows(rows, emptyList(), rows[0].key).isEmpty())
    }
}
