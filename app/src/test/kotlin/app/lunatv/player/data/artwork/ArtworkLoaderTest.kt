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
    @Test fun vodArtworkReusesRamButNeverWritesOrReadsDisk() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("vod-ram-only").toFile()
        try {
            MockWebServer().use { server ->
                repeat(2) { server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
                    .setBody(okio.Buffer().write(png()))) }
                val url = server.url("/poster.png").toString()
                val scope = "vod:source"
                val disk = ArtworkDiskCache(dir)
                val loader = ArtworkLoader(disk = disk)
                val first = requireNotNull(loader.load(scope, listOf(url), 384))
                assertSame(first, loader.cachedCandidate(scope, listOf(url), 384))
                assertSame(first, loader.load(scope, listOf(url), 384))
                assertEquals(1, server.requestCount)
                assertFalse(dir.resolve("vod").exists())
                val reopened = ArtworkLoader(disk = ArtworkDiskCache(dir))
                assertNull(reopened.load(scope, listOf(url), 384, cacheOnly = true))
                assertNotNull(reopened.load(scope, listOf(url), 384))
                assertEquals(2, server.requestCount)
                assertFalse(dir.resolve("vod").exists())
            }
        } finally { dir.deleteRecursively() }
    }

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

    private fun png() = java.util.Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAEElEQVR4AQEFAPr/AP////8J+wP9o9FJCgAAAABJRU5ErkJggg==")

    private fun request(policy: app.lunatv.core.ChannelLogoSource = app.lunatv.core.ChannelLogoSource.PLAYLIST_ONLY) =
        LiveLogoRequest("source", "generation", 0, "channel", policy, emptyList(), null, null, 0L)

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun liveLogoRouteReturnsDecodedBitmapWithoutResolvingMetadataAgain() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(png())))
            var now = 1000L
            val loader = ArtworkLoader(nowMs = { now })
            val key = request()
            val url = server.url("/logo.png").toString()
            var resolves = 0
            val image = loader.loadLive(key, false) { resolves++; url }
            assertNotNull(image)
            assertSame(image, loader.cachedLive(key))
            assertSame(image, loader.loadLive(key, false) { error("Must reuse resolved route") })
            assertEquals(1, resolves)
            assertEquals(1, server.requestCount)
            assertNull(loader.cachedLive(key.copy(generation = "new")))
            assertNull(loader.cachedLive(key.copy(publication = 1L)))
            assertNull(loader.cachedLive(key.copy(policy = app.lunatv.core.ChannelLogoSource.EPG_ONLY)))
            now += 900_000L
            assertNull(loader.cachedLive(key))
            loader.trimMemory()
            assertNull(loader.cachedLive(key))
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun cacheOnlyFallbackDoesNotSuppressUnknownPreferredImage() = runBlocking {
        MockWebServer().use { server ->
            val dir = java.nio.file.Files.createTempDirectory("logo-route").toFile()
            try {
                val preferred = server.url("/preferred.png").toString()
                val fallback = server.url("/fallback.png").toString()
                val disk = ArtworkDiskCache(dir)
                disk.write(app.lunatv.core.ArtworkPolicy.cacheKey("epg-live", fallback, 128), true, png(), 60_000L)
                val loader = ArtworkLoader(disk = disk)
                val key = request(app.lunatv.core.ChannelLogoSource.PLAYLIST_FIRST)
                fun url(origin: app.lunatv.core.LogoOrigin) =
                    if (origin == app.lunatv.core.LogoOrigin.PLAYLIST) preferred else fallback
                val local = loader.loadLive(key, true) { url(it) }
                assertNotNull(local)
                assertNull(loader.cachedLive(key))
                assertEquals(0, server.requestCount)
                server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(png())))
                val loaded = loader.loadLive(key, false) { url(it) }
                assertNotNull(loaded)
                assertNotSame(local, loaded)
                assertSame(loaded, loader.cachedLive(key))
                assertEquals("/preferred.png", server.takeRequest().path)
                assertEquals(1, server.requestCount)
            } finally { dir.deleteRecursively() }
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun vodEvictionDoesNotEvictLiveBitmapWithinSameTotalBudget() = runBlocking {
        MockWebServer().use { server ->
            val bytes = png()
            val sample = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
            val weight = sample.allocationByteCount
            sample.recycle()
            repeat(4) { server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(bytes))) }
            val loader = ArtworkLoader(ramBytes = weight * 2)
            val key = request()
            val logo = loader.loadLive(key, false) { server.url("/logo.png").toString() }
            assertNotNull(logo)
            repeat(3) { i ->
                assertNotNull(loader.load("vod:source", listOf(server.url("/vod-$i.png").toString()), 128))
            }
            assertSame(logo, loader.cachedLive(key))
            assertEquals(4, server.requestCount)
            loader.trimMemory()
            assertNull(loader.cachedLive(key))
        }
    }

    @Test fun twoSlowVodRequestsLeaveATransportSlotForLiveLogo() = runBlocking {
        MockWebServer().use { server ->
            val release = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.path != "/live.png") release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(404)
                }
            }
            val scope = "vod:source"
            val urls = (0..100).map { server.url("/vod-$it.png").toString() }
                .distinctBy { (app.lunatv.core.ArtworkPolicy.cacheKey(scope, it, 128).hashCode() and Int.MAX_VALUE) % 64 }
                .take(3)
            assertEquals(3, urls.size)
            val loader = ArtworkLoader()
            val vod = urls.map { url -> async { loader.load(scope, listOf(url), 128) } }
            try {
                kotlinx.coroutines.withTimeout(5_000) {
                    while (server.requestCount < 2) kotlinx.coroutines.delay(10)
                }
                kotlinx.coroutines.withTimeout(2_000) {
                    assertNull(loader.load("epg-live", listOf(server.url("/live.png").toString()), 128, channelLogo = true))
                }
                assertEquals(3, server.requestCount)
            } finally { release.countDown(); vod.awaitAll() }
        }
    }

    @Test fun queuedBackgroundVodLeavesOneSlotForVisiblePosterAndOneForLive() = runBlocking {
        MockWebServer().use { server ->
            val release = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/background") == true)
                        release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(404)
                }
            }
            val scope = "vod:source"
            fun stripe(url: String) = (app.lunatv.core.ArtworkPolicy.cacheKey(scope, url, 128).hashCode() and Int.MAX_VALUE) % 64
            val background = (0..100).map { server.url("/background-$it").toString() }
                .distinctBy(::stripe).take(2)
            val visible = (0..100).map { server.url("/visible-$it").toString() }
                .first { url -> background.none { stripe(it) == stripe(url) } }
            val loader = ArtworkLoader()
            val jobs = background.map { url -> async { loader.load(scope, listOf(url), 128, backgroundVod = true) } }
            try {
                kotlinx.coroutines.withTimeout(5_000) {
                    while (server.requestCount < 1) kotlinx.coroutines.delay(10)
                }
                kotlinx.coroutines.withTimeout(2_000) {
                    assertNull(loader.load(scope, listOf(visible), 128))
                    assertNull(loader.load("epg-live", listOf(server.url("/live.png").toString()), 128, channelLogo = true))
                }
                assertEquals(3, server.requestCount)
            } finally { release.countDown(); jobs.awaitAll() }
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun speculativeVodNeverEvictsExistingBitmapOrPoisonsMissCache() = runBlocking {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(png()))) }
            val scope = "vod:source"
            val first = server.url("/visible.png").toString()
            val next = server.url("/next.png").toString()
            val bytes = png()
            val weight = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).allocationByteCount
            val loader = ArtworkLoader(ramBytes = weight * 2)
            val bitmap = requireNotNull(loader.load(scope, listOf(first), 128))
            assertNull(loader.load(scope, listOf(next), 128, backgroundVod = true, prefetch = true))
            assertSame(bitmap, loader.cachedCandidate(scope, listOf(first), 128))
            assertNull(loader.load(scope, listOf(next, first), 128, backgroundVod = true, prefetch = true))
            assertFalse(loader.knownUnavailable(scope, next, 128))
            assertEquals(1, server.requestCount)
            assertNotNull(loader.load(scope, listOf(next), 128))
            assertEquals(2, server.requestCount)
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun visiblePeekLoadsWithFullCacheAndObservesLaterRamPublication() = runBlocking {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(png()))) }
            val scope = "vod:source"
            val first = server.url("/visible.png").toString()
            val next = server.url("/peek.png").toString()
            val bytes = png()
            val weight = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).allocationByteCount
            val loader = ArtworkLoader(ramBytes = weight * 2)
            assertNotNull(loader.load(scope, listOf(first), 128))
            assertNull(loader.load(scope, listOf(next), 128, backgroundVod = true, prefetch = true))
            val observer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                loader.awaitVodCandidate(scope, listOf(next), 128)
            }
            try {
                assertFalse(observer.isCompleted)
                assertEquals(1, server.requestCount)
                val image = requireNotNull(loader.load(scope, listOf(next), 128, backgroundVod = true))
                assertSame(image, kotlinx.coroutines.withTimeout(2_000) { observer.await() })
                assertSame(image, loader.awaitVodCandidate(scope, listOf(next), 128))
                assertNull(loader.awaitVodCandidate(scope, emptyList(), 128))
                assertEquals(2, server.requestCount)
            } finally { observer.cancel() }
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
