package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StalkerGuideCacheTest {
    @Test fun cacheScopesGenerationAndAppliesShiftOnce() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) = MockResponse().setBody(body)
            server.enqueue(reply("""{"js":{"token":"portal-token"}}"""))
            server.enqueue(reply("""{"js":{"id":"registered","auth":1}}"""))
            repeat(2) {
                server.enqueue(reply("""{"js":{"total_items":1,"data":[{"id":"rec","ch_id":"42","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"Show","mark_archive":1}]}}"""))
            }
            var now = 0L
            val cache = StalkerGuideCache { now }
            val ref = PlaylistRef("source", "generation", 0, "stable")
            val window = GuideWindow(1_800_000_060_000L, 1_800_003_660_000L)
            StalkerApi(Connection(server.url("/portal.php").toString(), mac = "00:1A:79:11:22:33")).use { api ->
                assertNull(cache.cached(ref, "42", window, 1))
                val row = cache.load(ref, "42", window, 1, api, false).programmes.single()
                assertEquals(window.startMs, row.startMs)
                assertEquals(window.endMs, row.endMs)
                assertEquals("rec", row.catchupId)
                assertEquals(row, cache.cached(ref, "42", window, 1)?.programmes?.single())
                assertEquals(4, server.requestCount)
                assertNull(cache.cached(PlaylistRef("source", "changed", 0, "stable"), "42", window, 1))
                now = 600_001L
                assertNull(cache.cached(ref, "42", window, 1))
                cache.clear("source")
            }
        }
    }

    @Test fun bulkCoverageServesTwoChannelsWithOneRequestAndShortEpgIsNotADay() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) = MockResponse().setBody(body)
            server.enqueue(reply("""{"js":{"token":"portal-token"}}"""))
            server.enqueue(reply("""{"js":{"id":"registered","auth":1}}"""))
            server.enqueue(reply("""{"js":{"data":[{"id":"a","ch_id":"42","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"A"},{"id":"b","ch_id":"43","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"B"}]}}"""))
            server.enqueue(reply("""{"js":[{"id":"c","ch_id":"44","start_timestamp":1800000000,"stop_timestamp":1800003600,"name":"C"}]}"""))
            val cache = StalkerGuideCache { 0L }
            val ref = PlaylistRef("source", "generation", 0, "stable")
            val other = PlaylistRef("source", "generation", 1, "other")
            val shortRef = PlaylistRef("source", "generation", 2, "short")
            val window = GuideWindow(1_800_000_000_000L, 1_800_003_600_000L)
            StalkerApi(Connection(server.url("/portal.php").toString(), mac = "00:1A:79:11:22:33")).use { api ->
                assertEquals("A", cache.load(ref, "42", window, 0, api, false, true).programmes.single().title)
                assertEquals("B", cache.load(other, "43", window, 0, api, false, true).programmes.single().title)
                assertEquals(3, server.requestCount)
                assertNull(cache.cached(shortRef, "44", window, 0))
                assertEquals("C", cache.warmNowNext(shortRef, "44", window, 0, api)?.programmes?.single()?.title)
                assertNull(cache.cached(shortRef, "44", window, 0))
                assertEquals("C", cache.cachedNowNext(shortRef, "44", window, 0)?.programmes?.single()?.title)
                cache.warmNowNext(shortRef, "44", window, 0, api)
                assertEquals(4, server.requestCount)
                assertNull(cache.cached(ref, "42", GuideWindow(window.startMs, window.endMs + 1), 0))
                cache.trimMemory()
                assertNull(cache.cached(ref, "42", window, 0))
                assertNull(cache.cachedNowNext(shortRef, "44", window, 0))
                assertEquals(4, server.requestCount)
                cache.clear("source")
                assertNull(cache.cached(ref, "42", window, 0))
            }
        }
    }

}
