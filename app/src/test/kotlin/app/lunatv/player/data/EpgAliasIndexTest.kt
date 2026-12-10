package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class EpgAliasIndexTest {
    private fun row(id: String, label: String) = EpgChannelNameRow("global", "generation", id,
        app.lunatv.core.GuideChannelNames.normalize(label), label)
    @Test fun standaloneOrigFallbackPreservesStrictNamesAndAmbiguity() {
        val rows = listOf(row("viju", "Viju TV1000"), row("news", "News HD"),
            row("shift", "News +2"), row("original", "Original"))
        val index = EpgAliasIndex(rows)
        assertEquals(EpgMatch("viju", EpgMatchKind.RELAXED), index.names(listOf("Viju TV1000 orig")))
        assertEquals(EpgMatch("viju", EpgMatchKind.RELAXED), index.names(listOf("RU: Viju TV1000 (ORIG)")))
        assertEquals(EpgMatch("news", EpgMatchKind.RELAXED), index.names(listOf("News orig")))
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("News +3 orig")).kind)
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("Originalorig")).kind)
        assertEquals(EpgMatch("explicit", EpgMatchKind.NAME),
            EpgAliasIndex(rows + row("explicit", "Viju TV1000 orig")).names(listOf("Viju TV1000 orig")))
        assertEquals(EpgMatchKind.AMBIGUOUS,
            EpgAliasIndex(rows + row("duplicate", "Viju TV1000")).names(listOf("Viju TV1000 orig")).kind)
    }

    @Test fun resolvesQualityAndPrefixOnlyWhenUnique() {
        val index = EpgAliasIndex(listOf(row("one", "Первый канал"), row("two", "Россия 24"),
            row("three", "News HD"), row("four", "News FHD")))
        assertEquals(EpgMatch("one", EpgMatchKind.RELAXED), index.names(listOf("RU: Первый канал FHD")))
        assertEquals(EpgMatch("two", EpgMatchKind.RELAXED), index.names(listOf("Россия24 HD")))
        assertEquals(EpgMatchKind.AMBIGUOUS, index.names(listOf("News UHD")).kind)
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("Первый канал +2")).kind)
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("Россия 1")).kind)
    }
    @Test fun textualIdentifiersPreserveVariantsAndRejectAmbiguity() {
        val index = EpgAliasIndex(listOf(row("DasErste.de", "Das Erste"),
            row("news+2", "News +2"), row("abc", "Shared name"), row("xyz", "Shared name")))
        assertEquals(EpgMatch("DasErste.de", EpgMatchKind.ID_ALIAS), index.identifier("Das_Erste.DE"))
        assertEquals(EpgMatchKind.MISSING, index.identifier("DasErste.at").kind)
        assertEquals(EpgMatchKind.MISSING, index.identifier("news-2").kind)
        assertEquals(EpgMatchKind.MISSING, index.identifier("123456").kind)
        assertEquals(EpgMatchKind.AMBIGUOUS, index.identifier("Shared.name").kind)
    }
    @Test fun fhdPrefersHdOverOtherQualityAndOrigIsTechnicalSuffix() {
        val index = EpgAliasIndex(listOf(row("first-hd", "Первый канал HD"),
            row("first-sd", "Первый канал SD"), row("ntv", "НТВ HD"),
            row("ntv-shift", "НТВ +2 HD"), row("russia1", "Россия 1 HD"),
            row("russia24", "Россия 24 HD")))
        assertEquals(EpgMatch("first-hd", EpgMatchKind.RELAXED), index.names(listOf("Первый канал FHD")))
        assertEquals(EpgMatch("ntv", EpgMatchKind.RELAXED), index.names(listOf("НТВ HD orig")))
        assertEquals(EpgMatch("ntv", EpgMatchKind.RELAXED), index.names(listOf("НТВ")))
        assertEquals(EpgMatch("russia1", EpgMatchKind.RELAXED), index.names(listOf("Россия 1 FHD")))
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("НТВ +3 FHD")).kind)
        assertEquals(EpgMatchKind.AMBIGUOUS, index.names(listOf("Первый канал")).kind)
    }
    @Test fun displayNameWinsOverRawIdentifierAliasButRealDuplicatesStayAmbiguous() {
        val raw = EpgChannelNameRow("global", "generation", "Первый канал", "", "Первый канал")
        val index = EpgAliasIndex(listOf(raw, row("correct", "Первый канал")))
        assertEquals(EpgMatch("correct", EpgMatchKind.NAME), index.names(listOf("Первый канал")))
        val duplicate = EpgAliasIndex(listOf(row("a", "Первый канал HD"), row("b", "Первый канал HD")))
        assertEquals(EpgMatchKind.AMBIGUOUS, duplicate.names(listOf("Первый канал FHD")).kind)
    }
    @Test fun earlierFeedWinsOverLaterDuplicateWithoutHidingSameFeedAmbiguity() {
        fun fromFeed(id: String, label: String, priority: Int) =
            EpgChannelNameRow("global", "generation", id,
                app.lunatv.core.GuideChannelNames.normalize(label), label, feedPriority = priority)
        val rows = listOf(fromFeed("late", "Первый канал HD", 2),
            fromFeed("early", "Первый канал HD", 0), fromFeed("other", "Первый канал HD", 1),
            fromFeed("new", "НТВ", 2))
        for (ordered in listOf(rows, rows.reversed())) {
            val index = EpgAliasIndex(ordered)
            assertEquals(EpgMatch("early", EpgMatchKind.NAME), index.names(listOf("Первый канал HD")))
            assertEquals(EpgMatch("early", EpgMatchKind.RELAXED), index.names(listOf("Первый канал FHD")))
            assertEquals(EpgMatch("new", EpgMatchKind.NAME), index.names(listOf("НТВ")))
        }
        val ambiguous = EpgAliasIndex(rows + fromFeed("early-duplicate", "Первый канал HD", 0))
        assertEquals(EpgMatchKind.AMBIGUOUS, ambiguous.names(listOf("Первый канал HD")).kind)
    }
}
