package app.lunatv.player.data.artwork

import android.app.Application
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ArtworkLoaderTest {
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun diskLogoDoesNotWaitForThreeSlowNetworkMisses() = runBlocking {
        val directory = java.nio.file.Files.createTempDirectory("logo-priority").toFile()
        try {
            MockWebServer().use { server ->
                val scope = "epg-live"
                val url = server.url("/cached.png").toString()
                val key = app.lunatv.core.ArtworkPolicy.cacheKey(scope, url, 128)
                fun stripe(value: String) = (value.hashCode() and Int.MAX_VALUE) % 64
                val candidates = (0..4096).map { server.url("/slow-$it.png").toString() }
                val collision = candidates.first { stripe(app.lunatv.core.ArtworkPolicy.cacheKey(scope, it, 128)) == stripe(key) }
                val urls = listOf(collision) + candidates
                    .filter { stripe(app.lunatv.core.ArtworkPolicy.cacheKey(scope, it, 128)) != stripe(key) }
                    .distinctBy { stripe(app.lunatv.core.ArtworkPolicy.cacheKey(scope, it, 128)) }.take(2)
                assertEquals(3, urls.size)
                val release = java.util.concurrent.CountDownLatch(1)
                server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                    override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                        release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        return MockResponse().setResponseCode(404)
                    }
                }
                val disk = ArtworkDiskCache(directory)
                // Valid 1x1 RGBA PNG fixture, independent of java.desktop and
                // legacy Robolectric bitmap compression.
                val bytes = java.util.Base64.getDecoder().decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAEElEQVR4AQEFAPr/AP////8J+wP9o9FJCgAAAABJRU5ErkJggg==")
                assertNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                disk.write(key, true, bytes, 60_000L)
                val loader = ArtworkLoader(disk = disk)
                val slow = urls.map { pending -> async { loader.load(scope, listOf(pending), 128, channelLogo = true) } }
                try {
                    kotlinx.coroutines.withTimeout(5_000) {
                        while (server.requestCount < 3) kotlinx.coroutines.delay(10)
                    }
                    val cached = kotlinx.coroutines.withTimeout(2_000) {
                        loader.load(scope, listOf(url), 128, channelLogo = true, cacheOnly = true)
                    }
                    assertNotNull(cached)
                    assertEquals(3, server.requestCount)
                    assertEquals(1L, loader.cacheUsage().diskHits)
                } finally { release.countDown(); slow.awaitAll() }
            }
        } finally { directory.deleteRecursively() }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun scrollingAwayDoesNotRestartAnAdmittedLogoRequestAndReimportReusesBitmap() = runBlocking {
        MockWebServer().use { server ->
            val bytes = java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAEElEQVR4AQEFAPr/AP////8J+wP9o9FJCgAAAABJRU5ErkJggg==")
            val release = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(bytes))
                }
            }
            val loader = ArtworkLoader()
            val url = server.url("/logo.png").toString()
            val first = async { loader.load("live:source:one", listOf(url), 128, channelLogo = true) }
            try {
                kotlinx.coroutines.withTimeout(5_000) {
                    while (server.requestCount == 0) kotlinx.coroutines.delay(10)
                }
                first.cancel()
            } finally { release.countDown(); first.join() }
            val cached = loader.load("live:source:two", listOf(url), 128, channelLogo = true, cacheOnly = true)
            assertNotNull(cached)
            assertSame(cached, loader.load("live:source:one", listOf(url), 128, channelLogo = true))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun concurrentMissingLogosShareOneRequestAndRetryAfterExpiry() = runBlocking {
        MockWebServer().use { server ->
            repeat(8) { server.enqueue(MockResponse().setResponseCode(404)) }
            var clock = 1000L
            val loader = ArtworkLoader(nowMs = { clock })
            val url = server.url("/logo.png").toString()
            assertFalse(loader.knownUnavailable("epg-live", url, 128))
            val results = List(3) { async { loader.load("epg-live", listOf(url), 128) } }.awaitAll()
            assertTrue(loader.knownUnavailable("epg-live", url, 128))
            assertFalse(loader.knownUnavailable("another-source", url, 128))
            assertFalse(loader.knownUnavailable("epg-live", url, 256))
            assertTrue(results.all { it == null })
            assertEquals(1, server.requestCount)
            clock += 29_999L
            assertNull(loader.load("epg-live", listOf(url), 128))
            assertEquals(1, server.requestCount)
            clock++
            assertFalse(loader.knownUnavailable("epg-live", url, 128))
            assertNull(loader.load("epg-live", listOf(url), 128))
            assertEquals(2, server.requestCount)
            assertNull(loader.load("another-source", listOf(url), 128))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun missingPreferredLogoDoesNotSuppressDifferentFallback() = runBlocking {
        MockWebServer().use { server ->
            repeat(4) { server.enqueue(MockResponse().setResponseCode(404)) }
            val loader = ArtworkLoader(nowMs = { 1000L })
            val first = server.url("/preferred.png").toString()
            val second = server.url("/fallback.png").toString()
            assertNull(loader.load("logos", listOf(first, second), 128))
            assertEquals("/preferred.png", server.takeRequest().path)
            assertEquals("/fallback.png", server.takeRequest().path)
            assertNull(loader.load("logos", listOf(first, second), 128))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun liveLogoFailuresAndNegativeCacheAreCountedWithoutCountingVod() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(404))
            val loader = ArtworkLoader(nowMs = { 1000L })
            val url = server.url("/logo.png").toString()
            assertNull(loader.load("epg-live", listOf(url), 128, channelLogo = true))
            assertNull(loader.load("epg-live", listOf(url), 128, channelLogo = true))
            assertNull(loader.load("live:source:generation", listOf(null), 128, channelLogo = true))
            assertNull(loader.load("vod:source", listOf(url), 128))
            val epg = loader.diagnostics.snapshot(LogoSource.EPG)
            val playlist = loader.diagnostics.snapshot(LogoSource.PLAYLIST)
            assertEquals(1L, epg.getValue(LogoEvent.HTTP))
            assertEquals(1L, epg.getValue(LogoEvent.NEGATIVE_HIT))
            assertEquals(1L, playlist.getValue(LogoEvent.NO_URL))
            assertEquals(0L, playlist.getValue(LogoEvent.HTTP))
            assertEquals(2, server.requestCount)
        }
    }


    @Test fun cacheOnlyLookaheadDoesNotFetchOrPoisonNegativeCache() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            val loader = ArtworkLoader(nowMs = { 1000L })
            val url = server.url("/logo.png").toString()
            val scope = "live:source:generation"
            assertNull(loader.load(scope, listOf(url), 128, channelLogo = true, cacheOnly = true))
            assertEquals(0, server.requestCount)
            assertFalse(loader.knownUnavailable(scope, url, 128))
            assertEquals(0L, loader.cacheUsage().networkRequests)
            assertNull(loader.load(scope, listOf(url), 128, channelLogo = true))
            assertEquals(1, server.requestCount)
            assertEquals(1L, loader.cacheUsage().networkRequests)
            assertTrue(loader.knownUnavailable(scope, url, 128))
        }
    }

}
