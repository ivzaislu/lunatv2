package app.lunatv.core

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class PlaylistIndexTest {
    private fun seed(i: Int, title: String = "Channel $i", group: String? = "Group",
                     tvg: String? = null, url: String = "https://stream.test/$i") =
        PlaylistSeed(i, title, group, null, tvg, PlaylistIdentity.streamKey(url, emptyMap()))

    @Test fun streamedDigestPreservesIdentityAndNestedDigestIsIndependent() {
        val parts = listOf("version", "", "кино", "123", "🧪")
        assertEquals(PlaylistIdentity.digest(*parts.toTypedArray()), PlaylistIdentity.digestParts(parts.asSequence()))
        val inner = PlaylistIdentity.digest("inner")
        assertEquals(PlaylistIdentity.digest("outer", inner),
            PlaylistIdentity.digestParts(sequence { yield("outer"); yield(PlaylistIdentity.digest("inner")) }))
    }

    @Test fun groupsAndPageBoundariesKeepPlaylistOrder() {
        val index = PlaylistIndex.build("source", "generation",
            (0..100).map { seed(it, group = if (it % 2 == 0) "Even" else null) })
        assertEquals(101, index.count)
        assertEquals(listOf("Even", ""), index.groups.map { it.name })
        assertEquals(50, index.page(null, 0).size)
        assertEquals(100, index.page(null, 2).single().ref.ordinal)
        assertTrue(index.page(null, 3).isEmpty())
        val even = index.groups.first().id
        assertEquals(100, index.page(even, 1).single().ref.ordinal)
        assertEquals(1, index.pageOf(even, index.page(even, 1).single().ref.stableId))
    }

    @Test fun ordinalLookupAndGroupSortingReuseExistingRows() {
        val index = PlaylistIndex.build("source", "generation",
            (0..100).map { seed(it, group = if (it % 2 == 0) "Z" else "A") })
        val ref = index.snapshotRows()[100].ref
        val group = index.groups.first().id
        assertSame(index, index.withGroups(PlaylistGroupPolicy()))
        val sorted = index.withGroups(PlaylistGroupPolicy(alphabetical = true))
        assertSame(index.snapshotRows(), sorted.snapshotRows())
        assertSame(index.filtered(group, CatalogQuery()), sorted.filtered(group, CatalogQuery()))
        assertEquals(100, index.positionOf(ref))
        assertEquals(50, index.positionOf(ref, group))
        assertSame(ref, index.rowAt(50, group)?.ref)
        assertEquals(-1, index.positionOf(ref, index.groups.last().id))
        assertEquals(-1, index.positionOf(PlaylistRef("source", "old", 100, ref.stableId)))
        assertEquals(-1, index.positionOf(PlaylistRef("source", "generation", 100, "wrong")))
        val hidden = index.withGroups(PlaylistGroupPolicy(overrides = mapOf(group to false)))
        assertEquals(-1, hidden.positionOf(ref))
    }

    @Test fun individualChannelVisibilityPreservesIdentityAndGroupPolicy() {
        val base = PlaylistIndex.build("one", "g1", listOf(seed(0, group = "News", tvg = "a"),
            seed(1, group = "News", tvg = "b"), seed(2, group = "Sport", tvg = "c")))
        val hidden = base.snapshotRows()[1].ref
        val policy = PlaylistGroupPolicy().setChannelVisible(hidden.stableId, false)
        val filtered = base.withGroups(policy)
        assertEquals(2, filtered.count)
        assertEquals(listOf(1, 1), filtered.groups.map { it.count })
        assertNull(filtered.find(hidden.stableId))
        assertEquals(-1, filtered.positionOf(hidden))
        assertSame(base.snapshotRows()[0].ref, filtered.snapshotRows()[0].ref)
        val restored = base.withGroups(policy.setChannelVisible(hidden.stableId, true))
        assertSame(base, restored)
        val refreshed = PlaylistIndex.build("one", "g2", listOf(seed(0, "Renamed", "News", "b"),
            seed(1, "Other", "News", "a")))
        assertEquals(listOf("Other"), refreshed.withGroups(policy).snapshotRows().map { it.title })
        val blocked = policy.setVisible(base.groups.first().id, false)
        assertEquals(1, base.withGroups(blocked).count)
        assertEquals(2, base.withGroups(blocked.setAll(base.groups.map { it.id }, true)).count)
        assertEquals(3, base.count)
    }

    @Test fun combinedPlaylistsMergeEqualGroupNamesWithoutChangingRefs() {
        val one = PlaylistIndex.build("one", "g1", listOf(seed(0, group = "News", tvg = "same"),
            seed(1, group = "Sport")))
        val two = PlaylistIndex.build("two", "g2", listOf(seed(0, group = "News", tvg = "same"),
            seed(1, group = "Films")))
        val all = PlaylistIndex.combine(listOf(one, two))
        assertEquals(4, all.count)
        assertEquals(listOf("News", "Sport", "Films"), all.groups.map { it.name })
        val news = all.filtered(all.groups.first().id, CatalogQuery())
        assertEquals(2, news.size)
        assertSame(one.page(null, 0).first().ref, news.first().ref)
        assertSame(two.page(null, 0).first().ref, news.last().ref)
        assertNotEquals(news.first().ref.stableId, news.last().ref.stableId)
        assertThrows(IllegalArgumentException::class.java) { PlaylistIndex.combine(listOf(one, one)) }
        assertThrows(CancellationException::class.java) {
            PlaylistIndex.combine(listOf(one, two)) { throw CancellationException() }
        }
    }

    @Test fun stableUniqueTvgSurvivesOrderTitleAndTokenChanges() {
        val first = PlaylistIndex.build("source", "old", listOf(seed(0, tvg = "id"),
            seed(1, tvg = "other")))
        val next = PlaylistIndex.build("source", "new", listOf(seed(0, tvg = "other"),
            seed(1, title = "Renamed", tvg = "id", url = "https://stream.test/new?token=changed")))
        assertEquals(first.page(null, 0)[0].ref.stableId, next.page(null, 0)[1].ref.stableId)
        assertNotEquals(first.page(null, 0)[0].ref.generation, next.page(null, 0)[1].ref.generation)
    }

    @Test fun collisionsAndIdenticalDuplicatesRemainDistinct() {
        val seeds = listOf(seed(0, "One", tvg = "same", url = "https://stream.test/a"),
            seed(1, "Two", tvg = "same", url = "https://stream.test/b"),
            seed(2, "Two", tvg = "same", url = "https://stream.test/b"))
        val rows = PlaylistIndex.build("source", "gen", seeds).page(null, 0)
        assertEquals(3, rows.map { it.ref.stableId }.distinct().size)
        val reordered = PlaylistIndex.build("source", "gen2", listOf(
            seed(0, "Two", tvg = "same", url = "https://stream.test/b"),
            seed(1, "One", tvg = "same", url = "https://stream.test/a"),
            seed(2, "Two", tvg = "same", url = "https://stream.test/b"))).page(null, 0)
        assertEquals(rows[0].ref.stableId, reordered[1].ref.stableId)
        assertEquals(rows[1].ref.stableId, reordered[0].ref.stableId)
        assertEquals(rows[2].ref.stableId, reordered[2].ref.stableId)
    }

    @Test fun identitiesAreSourceScopedCanonicalAndRedacted() {
        assertEquals(PlaylistIdentity.streamKey("https://s.test/x", mapOf("User-Agent" to "a", "Cookie" to "b")),
            PlaylistIdentity.streamKey("https://s.test/x", mapOf("cookie" to "b", "user-agent" to "a")))
        assertNotEquals(PlaylistIdentity.digest("ab", "c"), PlaylistIdentity.digest("a", "bc"))
        val row = PlaylistIndex.build("one", "gen", listOf(seed(0))).page(null, 0).single()
        val other = PlaylistIndex.build("two", "gen", listOf(seed(0))).page(null, 0).single()
        assertNotEquals(row.ref.stableId, other.ref.stableId)
        assertFalse(row.toString().contains("Channel"))
        assertEquals("PlaylistRef(redacted)", row.ref.toString())
    }

    @Test fun cancellationAndInvalidPagingDoNotProducePartialIndex() {
        assertThrows(CancellationException::class.java) {
            PlaylistIndex.build("s", "g", (0..1000).map { seed(it) }) { throw CancellationException() }
        }
        val index = PlaylistIndex.build("s", "g", listOf(seed(0)))
        assertThrows(IllegalArgumentException::class.java) { index.page(null, -1) }
        assertThrows(IllegalArgumentException::class.java) { index.page(null, 0, 1000) }
    }

    @Test fun resolveAcceptsOnlySafeHttpUrlsWithoutChangingQuery() {
        assertTrue(PlaylistStreamPolicy.validUrl("https://s.test/x?token=secret"))
        assertFalse(PlaylistStreamPolicy.validUrl("https://user:pass@s.test/x"))
        assertFalse(PlaylistStreamPolicy.validUrl("file:///private"))
        assertFalse(PlaylistStreamPolicy.validUrl("https://s.test/x#fragment"))
        assertFalse(PlaylistStreamPolicy.validUrl("https://s.test/x\r\nHeader: value"))
    }
    @Test fun reusedDigestBuffersKeepOriginalLengthDelimitedEncoding() {
        fun reference(parts: Array<out String>): String {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            for (part in parts) {
                val bytes = part.toByteArray(Charsets.UTF_8)
                hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                hash.update(bytes)
            }
            return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val inputs = listOf(emptyArray<String>(), arrayOf(""), arrayOf("ab", "c"), arrayOf("a", "bc"),
            arrayOf("xmltv.v1", "канал", "1796558400000", "1796560200000", "Передача 📺"),
            arrayOf("x".repeat(9000), ""))
        repeat(5) {
            for (parts in inputs) assertEquals(reference(parts), PlaylistIdentity.digest(*parts))
        }
        val jobs = (1..4).map { n ->
            java.util.concurrent.Callable {
                inputs.all { parts -> reference(parts + n.toString()) == PlaylistIdentity.digest(*parts, n.toString()) }
            }
        }
        val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        try { assertTrue(executor.invokeAll(jobs).all { it.get() }) }
        finally { executor.shutdownNow() }
    }
    @Test fun groupVisibilityPreservesOriginalRefsAndNewGroupPolicy() {
        val index = PlaylistIndex.build("s", "gen", listOf(
            PlaylistSeed(0, "One", "Z", null, null, "one"),
            PlaylistSeed(1, "Two", "A", null, null, "two"),
            PlaylistSeed(2, "Three", "Z", null, null, "three")))
        val ids = index.groups.map { it.id }
        val policy = PlaylistGroupPolicy().setShowNew(ids, false).setVisible(ids[0], false)
        val filtered = index.withGroups(policy)
        assertEquals(1, filtered.count)
        assertEquals("A", filtered.groups.single().name)
        val ref = filtered.filtered(null, CatalogQuery()).single().ref
        assertEquals(1, ref.ordinal)
        assertEquals(index.filtered(null, CatalogQuery())[1].ref.stableId, ref.stableId)
        assertFalse(policy.visible("new"))
        val all = index.withGroups(policy.setAll(ids, true).copy(alphabetical = true))
        assertEquals(listOf("A", "Z"), all.groups.map { it.name })
        assertEquals(3, all.count)
        val hidden = index.withGroups(policy.setAll(ids, false))
        assertEquals(0, hidden.count)
        assertEquals(0, PlaylistIndex.combine(listOf(hidden)).count)
    }

}
