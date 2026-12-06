package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class GuideFeedsTest {
    private val first = "https://a.example/epg.xml.gz"
    private val second = "https://b.example/epg.xml"
    @Test fun explicitOrderAndLegacyCompatibility() {
        assertEquals(listOf(first), GuideFeeds.resolve(null, first, listOf(second)))
        assertEquals(listOf(second), GuideFeeds.resolve(emptyList(), first, listOf(second)))
        assertEquals(listOf(second, first), GuideFeeds.resolve(listOf(second, first), "", listOf(first)))
        assertEquals(listOf(first, second), GuideFeeds.resolve(null, "", listOf(first, first, "file:///tmp/x", second)))
    }
    @Test fun rejectsDuplicateAndUnsafeUrls() {
        assertThrows(IllegalArgumentException::class.java) { GuideFeeds.validate(listOf(first, " " + first)) }
        assertThrows(IllegalArgumentException::class.java) { GuideFeeds.validate(listOf("file:///tmp/epg")) }
        assertThrows(IllegalArgumentException::class.java) { GuideFeeds.validate(listOf("https://user:pass@example.com/")) }
        assertThrows(IllegalArgumentException::class.java) { GuideFeeds.validate(listOf("https://example.com/#fragment")) }
        assertThrows(IllegalArgumentException::class.java) { GuideFeeds.validate((1..33).map { "https://example.com/$it" }) }
    }
}
