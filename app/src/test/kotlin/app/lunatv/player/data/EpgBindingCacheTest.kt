package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class EpgBindingCacheTest {
    @Test fun cachesPositiveAndNegativeAndInvalidatesOnGenerationOrInputChange() {
        val cache = EpgBindingCache()
        var calls = 0
        fun resolve(revision: String = "one", names: List<String> = listOf("News"), manual: String? = null,
                    scope: String = "global"): EpgMatch =
            cache.resolve(scope, revision, null, names, manual) {
                calls++
                EpgMatch(manual, if (manual == null) EpgMatchKind.MISSING else EpgMatchKind.MANUAL)
            }
        assertEquals(EpgMatchKind.MISSING, resolve().kind)
        assertEquals(EpgMatchKind.MISSING, resolve().kind)
        assertEquals(1, calls)
        assertEquals("manual", resolve(manual = "manual").id)
        assertEquals("manual", resolve(manual = "manual").id)
        assertEquals(2, calls)
        resolve(names = listOf("Other"))
        resolve(revision = "two")
        resolve(revision = "two", scope = "other")
        assertEquals(5, calls)
        assertEquals(2L, cache.hits)
        assertEquals(5L, cache.misses)
    }

    @Test fun alternatingSourcesAndFeedSelectionsDoNotFlushValidEntries() {
        val cache = EpgBindingCache()
        var calls = 0
        fun resolve(revision: String, selection: String?) =
            cache.resolve("global", revision, "news", listOf("News"), null, selection) {
                calls++
                EpgMatch(revision, EpgMatchKind.EXACT)
            }
        assertEquals("a", resolve("a", "feed-a").id)
        assertEquals("b", resolve("b", "feed-b").id)
        assertEquals("a", resolve("a", "feed-a").id)
        assertEquals("b", resolve("b", "feed-b").id)
        assertEquals(2, calls)
        assertEquals(2L, cache.hits)
        assertEquals("a-new", resolve("a-new", "feed-a").id)
        assertEquals("b", resolve("b", "feed-b").id)
        assertEquals(3, calls)
    }

    @Test fun boundedLruAndOversizedInputs() {
        val cache = EpgBindingCache(maxEntries = 2, maxChars = 100)
        var calls = 0
        fun read(name: String) = cache.resolve("scope", "gen", null, listOf(name), null) {
            calls++
            EpgMatch(null, EpgMatchKind.MISSING)
        }
        read("a"); read("b"); read("a"); read("c")
        assertEquals(2, cache.size)
        read("b")
        assertEquals(4, calls)
        read("x".repeat(200)); read("x".repeat(200))
        assertEquals(6, calls)
        assertEquals(2, cache.size)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test fun preloadUsesOnlySpareCapacityAndDoesNotCountAsDemand() {
        val cache = EpgBindingCache(maxEntries = 2, maxChars = 1000)
        val missing = EpgMatch(null, EpgMatchKind.MISSING)
        val exact = EpgMatch("id", EpgMatchKind.EXACT)
        cache.resolve("scope", "rev", "hot", emptyList(), null) { exact }
        assertTrue(cache.preload("scope", "rev", "cold", listOf("News"), null, null, missing))
        assertFalse(cache.preload("scope", "rev", "extra", emptyList(), null, null, exact))
        assertFalse(cache.preload("scope", "rev", "cold", listOf("News"), null, null, exact))
        assertEquals(0L, cache.hits)
        assertEquals(1L, cache.misses)
        assertEquals("id", cache.resolve("scope", "rev", "hot", emptyList(), null) { error("evicted") }.id)
        assertEquals(EpgMatchKind.MISSING, cache.resolve("scope", "rev", "cold", listOf("News"), null) {
            error("not preloaded")
        }.kind)
        assertEquals("manual", cache.resolve("scope", "rev", "cold", listOf("News"), "manual") {
            EpgMatch("manual", EpgMatchKind.MANUAL)
        }.id)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test fun preloadHasConservativeTwoMiBAdmissionBudget() {
        val cache = EpgBindingCache()
        val match = EpgMatch("id", EpgMatchKind.EXACT)
        val name = "x".repeat(10_000)
        var accepted = 0
        repeat(150) { i ->
            if (cache.preload("scope", "rev", "id-$i", listOf(name), null, null, match)) accepted++
        }
        assertTrue(accepted in 1 until 150)
        assertEquals(accepted, cache.size)
        assertEquals(0L, cache.misses)
        assertEquals("id", cache.resolve("scope", "rev", "new", listOf(name), null) { match }.id)
    }

    @Test fun mutableCallerNamesCannotCorruptKey() {
        val cache = EpgBindingCache()
        val names = mutableListOf("first")
        fun read() = cache.resolve("scope", "gen", null, names, null) { EpgMatch(names.single(), EpgMatchKind.NAME) }
        assertEquals("first", read().id)
        names[0] = "second"
        assertEquals("second", read().id)
        names[0] = "first"
        assertEquals("first", read().id)
        assertEquals(1L, cache.hits)
    }
}
