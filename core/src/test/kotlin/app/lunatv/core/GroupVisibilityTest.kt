package app.lunatv.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GroupVisibilityTest {
    @Test fun explicitPrefixDisablesExistingAndFutureGroupsWithoutLosingTheirChoices() {
        assertEquals("US", GroupPrefix.code("US| NETFLIX"))
        assertEquals("DE", GroupPrefix.code(" de | Filme"))
        assertEquals("US", GroupPrefix.code("|US| Movies"))
        assertEquals("DE", GroupPrefix.code("[DE] Serien"))
        assertEquals("RU", GroupPrefix.code("RU: Фильмы"))
        assertEquals("FR", GroupPrefix.code("FR - Films"))
        assertEquals("UK", GroupPrefix.code("UK / Series"))
        assertEquals("TR", GroupPrefix.code("TR｜Dizi"))
        assertNull(GroupPrefix.code("US story"))
        assertNull(GroupPrefix.code("US-made"))
        assertNull(GroupPrefix.code("USA movies"))
        assertNull(GroupPrefix.code("Sports | HD"))
        val a = "a"
        val b = "b"
        val policy = PlaylistGroupPolicy().setVisible(b, false).setPrefix("US", false)
        assertFalse(policy.visible(a, "US| News"))
        assertFalse(policy.visible("new", "US| Future"))
        assertTrue(policy.visible(a, "RU| News"))
        val enabled = policy.setPrefix("US", true)
        assertTrue(enabled.visible(a, "US| News"))
        assertFalse(enabled.visible(b, "US| Sports"))
        assertTrue(policy.setAll(listOf(a, b), true).visible(a, "US| News"))
    }

    @Test fun fullCountryAndLanguagePrefixesShareTheExistingCode() {
        val names = mapOf(
            "TURKISH YABANCI" to "TR", "TURKISH NETFLIX" to "TR", "TURKISH ANIME" to "TR",
            "MALTA DRAMA" to "MT", "GREECE INTERNATIONAL SERIES" to "GR",
            "GREECE TURKISH SERIES" to "GR", "GREECE ANIME" to "GR", "GREECE KIDS" to "GR",
            "GREEK ASIATIKES SERIES" to "GR", "GREEK ELLINIKES SEIRES" to "GR",
            "GREEK REALITY SHOWS" to "GR", "GR| SERIES" to "GR", "[Greek] Series" to "GR",
            "turkish: Films" to "TR", "UNITED KINGDOM Movies" to "UK",
            "GERMAN NETFLIX" to "DE", "FRANCE Films" to "FR")
        names.forEach { (name, code) -> assertEquals(name, code, GroupPrefix.code(name)) }
        listOf("NETFLIX", "DRAMA", "ACTION MOVIES", "INTERNATIONAL SERIES",
            "BEST GREEK FILMS", "TURKISHNESS", "GREEKISH SERIES", "MALTAISE").forEach {
            assertNull(it, GroupPrefix.code(it))
        }
        val policy = PlaylistGroupPolicy().setVisible("greek-anime", false).setPrefix("GR", false)
        assertFalse(policy.visible("new", "GREECE FUTURE SERIES"))
        assertFalse(policy.visible("old", "GREEK REALITY SHOWS"))
        assertTrue(policy.visible("new", "TURKISH ANIME"))
        assertFalse(policy.setPrefix("GR", true).visible("greek-anime", "GREECE ANIME"))
        assertTrue(policy.setPrefix("GR", true).visible("old", "GREEK REALITY SHOWS"))
    }

    @Test fun bulletCountryPrefixesShareExistingBlocksAndPreserveIndividualChoices() {
        val names = mapOf(
            "TR • SEYAHAT / GEZI" to "TR",
            "DE • VISION KINO 2025 - 2026" to "DE",
            "DE • KINO" to "DE",
            "DE • ACTION & ABENTEUER" to "DE",
            "DE • 4K FILME" to "DE",
            "DE • ANIME" to "DE",
            "de·KINO" to "DE",
            "TR∙Dizi" to "TR",
            "GR‧Series" to "GR",
            "RU●Фильмы" to "RU",
            "FR⋅Films" to "FR",
            "JP・Anime" to "JP",
            "\uFEFF\u00A0DE\u00A0•\u00A0KINO" to "DE",
            "GERMAN•NETFLIX" to "DE",
            "TURKISH · ANIME" to "TR")
        names.forEach { (name, code) -> assertEquals(name, code, GroupPrefix.code(name)) }
        listOf("ACTION • MOVIES", "NETFLIX · FILMS", "Best DE • Films",
            "DE story", "DE-made", "DE.Films", "GERMANIC • Films").forEach {
            assertNull(it, GroupPrefix.code(it))
        }
        val policy = PlaylistGroupPolicy().setVisible("anime", false).setPrefix("DE", false)
        assertFalse(policy.visible("kino", "DE • KINO"))
        assertFalse(policy.visible("future", "DE·NEW"))
        assertTrue(policy.visible("travel", "TR • SEYAHAT / GEZI"))
        val enabled = policy.setPrefix("DE", true)
        assertTrue(enabled.visible("kino", "DE • KINO"))
        assertFalse(enabled.visible("anime", "DE • ANIME"))
    }

    @Test fun bulletCountryBlocksFilterTvIndex() {
        val index = PlaylistIndex.build("source", "generation", listOf(
            PlaylistSeed(0, "Kino", "DE • KINO", null, null, "one"),
            PlaylistSeed(1, "Anime", "DE • ANIME", null, null, "two"),
            PlaylistSeed(2, "Travel", "TR • SEYAHAT / GEZI", null, null, "three")))
        val filtered = index.withGroups(PlaylistGroupPolicy().setPrefix("DE", false))
        assertEquals(listOf("TR • SEYAHAT / GEZI"), filtered.groups.map { it.name })
        assertEquals(listOf(2), filtered.page(null, 0).map { it.ref.ordinal })
    }

    @Test fun tvIndexKeepsOnlyEnabledPrefixRows() {
        val index = PlaylistIndex.build("source", "generation", listOf(
            PlaylistSeed(0, "US", "US| News", null, null, "one"),
            PlaylistSeed(1, "DE", "DE| News", null, null, "two"),
            PlaylistSeed(2, "Other", "Other", null, null, "three")))
        val filtered = index.withGroups(PlaylistGroupPolicy().setPrefix("US", false))
        assertEquals(listOf("DE| News", "Other"), filtered.groups.map { it.name })
        assertEquals(2, filtered.count)
        assertEquals(listOf(1, 2), filtered.page(null, 0).map { it.ref.ordinal })
    }

    private class Part(override val sourceId: String) : PlayableVodRepository {
        val calls = mutableListOf<String?>()
        val rows = listOf(VodCategory("us", "US| Films"), VodCategory("de", "GERMAN Filme"),
            VodCategory("ru", "RUSSIAN Фильмы"), VodCategory("other", "Other"))
        override val supportsSearch = true
        override val supportsYearFilter = true
        override suspend fun categories(kind: MediaKind) = rows
        private fun item(kind: MediaKind, id: String, n: Int) =
            VodItem(VodKey(sourceId, kind, "$id-$n"), "$id-$n", categoryId = id)
        override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) =
            queryPage(kind, categoryId, VodQuery(), cursor)
        override suspend fun queryPage(kind: MediaKind, categoryId: String?, query: VodQuery,
                                       cursor: PageCursor?): VodPage {
            calls.add(categoryId)
            val category = categoryId ?: "us"
            val offset = cursor?.opaque?.toInt() ?: 0
            return VodPage(listOf(item(kind, category, offset)), if (offset == 0) PageCursor("1") else null)
        }
        override suspend fun details(key: VodKey) = VodItem(key, "Detail")
        override suspend fun seasons(series: VodKey) = listOf(VodSeason(1))
        override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?) = VodPage(emptyList())
        override suspend fun resolve(key: VodKey) = PlayableStream("https://example.test/stream")
    }

    @Test fun filteredAllAndSearchRouteOnlyToVisibleCategories() = runBlocking {
        val kind = MediaKind.MOVIE
        val base = Part("playlist")
        val policy = PlaylistGroupPolicy().setPrefix("US", false)
            .setVisible(vodGroupId(base.sourceId, kind, "ru"), false)
        val repo = VisibleVodRepository(base, kind, policy)
        assertEquals(listOf("de", "other"), repo.replaceCategories(base.rows).map { it.id })
        assertTrue(repo.queryPage(kind, "us", VodQuery(), null).items.isEmpty())
        assertTrue(base.calls.isEmpty())
        val query = VodQuery(text = "film")
        var cursor: PageCursor? = null
        val result = mutableListOf<String?>()
        do {
            val page = repo.queryPage(kind, null, query, cursor)
            result += page.items.map { it.categoryId }
            cursor = page.next
        } while (cursor != null)
        assertEquals(listOf("de", "de", "other", "other"), result)
        assertEquals(listOf("de", "de", "other", "other"), base.calls)
    }

    @Test fun combinedAllRespectsPerSourceAndPerKindPolicies() = runBlocking {
        val a = Part("a")
        val b = Part("b")
        val kind = MediaKind.SERIES
        val hidden = PlaylistGroupPolicy().setAll(a.rows.map { vodGroupId("a", kind, it.id) }, false)
            .setShowNew(a.rows.map { vodGroupId("a", kind, it.id) }, false)
        val left = VisibleVodRepository(a, kind, hidden)
        val right = VisibleVodRepository(b, kind, PlaylistGroupPolicy().setPrefix("US", false))
        val combined = CombinedVodRepository(listOf(left, right), "visible-revision")
        val groups = combined.replaceCategories(kind, mapOf("a" to a.rows, "b" to b.rows))
        assertFalse(groups.any { it.title.startsWith("US|") })
        val first = combined.page(kind, null, null)
        assertEquals("b", first.items.single().key.sourceId)
        assertEquals("de", first.items.single().categoryId)
        assertTrue(a.calls.isEmpty())
        assertEquals(listOf("de"), b.calls)
        assertNotEquals(vodGroupId("a", kind, "us"), vodGroupId("a", MediaKind.MOVIE, "us"))
    }

    @Test fun bulletCountryBlocksFilterMovieAndSeriesRoutes() = runBlocking {
        for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES)) {
            val base = Part("playlist")
            val categories = listOf(VodCategory("us", "TR • SEYAHAT / GEZI"),
                VodCategory("de", "DE • KINO"), VodCategory("ru", "DE • ANIME"))
            val repo = VisibleVodRepository(base, kind, PlaylistGroupPolicy().setPrefix("DE", false))
            assertEquals(listOf("us"), repo.replaceCategories(categories).map { it.id })
            assertTrue(repo.queryPage(kind, "de", VodQuery(), null).items.isEmpty())
            assertTrue(repo.queryPage(kind, "ru", VodQuery(), null).items.isEmpty())
            assertTrue(base.calls.isEmpty())
            assertEquals("us", repo.page(kind, null, null).items.single().categoryId)
            assertEquals(listOf("us"), base.calls)
        }
    }

    @Test fun noRestrictionsKeepOriginalAllRoute() = runBlocking {
        val base = Part("a")
        val repo = VisibleVodRepository(base, MediaKind.MOVIE, PlaylistGroupPolicy(alphabetical = true))
        repo.replaceCategories(base.rows)
        repo.page(MediaKind.MOVIE, null, null)
        assertEquals(listOf<String?>(null), base.calls)
    }
}
