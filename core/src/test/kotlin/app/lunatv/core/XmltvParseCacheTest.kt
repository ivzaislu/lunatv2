package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class XmltvParseCacheTest {
    @Test fun repeatedTimestampUsesOneParseAndCollisionsNeverChangeResults() {
        var calls = 0
        val cache = XmltvTimestampCache(1) { raw -> calls++; XmltvTime.parse(raw) }
        val first = "20261206120000 +0000"
        val second = "20261206120000 +0100"
        repeat(100) { assertEquals(XmltvTime.parse(first), cache.read(first)) }
        assertEquals(1, calls)
        assertEquals(XmltvTime.parse(second), cache.read(second))
        assertEquals(XmltvTime.parse(first), cache.read(first))
        assertEquals(3, calls)
        repeat(2) { assertNull(cache.read("invalid")) }
        assertEquals(4, calls)
        assertNull(cache.read(null))
        val large = " ".repeat(100) + first
        repeat(2) { assertEquals(XmltvTime.parse(large), cache.read(large)) }
        assertEquals(6, calls)
    }

    @Test fun canonicalIdsAreExactAndPoolIsBounded() {
        val pool = XmltvChannelIds(1)
        fun fresh(s: String) = String(s.toCharArray())
        val first = pool.canonical(fresh("One"))
        assertSame(first, pool.canonical(fresh("One")))
        assertEquals("one", pool.canonical(fresh("one")))
        val again = pool.canonical(fresh("One"))
        assertNotSame(first, again)
        assertEquals(first, again)
        val large = fresh("x".repeat(129))
        assertSame(large, pool.canonical(large))
        assertNotSame(large, pool.canonical(fresh(large)))
    }
}
