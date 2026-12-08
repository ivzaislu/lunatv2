package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class EpgAliasIndexTest {
    private fun row(id: String, label: String) = EpgChannelNameRow("global", "generation", id,
        app.lunatv.core.GuideChannelNames.normalize(label), label)
    @Test fun resolvesQualityAndPrefixOnlyWhenUnique() {
        val index = EpgAliasIndex(listOf(row("one", "Первый канал"), row("two", "Россия 24"),
            row("three", "News HD"), row("four", "News FHD")))
        assertEquals(EpgMatch("one", EpgMatchKind.RELAXED), index.names(listOf("RU: Первый канал FHD")))
        assertEquals(EpgMatch("two", EpgMatchKind.RELAXED), index.names(listOf("Россия24 HD")))
        assertEquals(EpgMatchKind.AMBIGUOUS, index.names(listOf("News UHD")).kind)
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("Первый канал +2")).kind)
        assertEquals(EpgMatchKind.MISSING, index.names(listOf("Россия 1")).kind)
    }
}
