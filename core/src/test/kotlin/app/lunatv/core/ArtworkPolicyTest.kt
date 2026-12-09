package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

import org.junit.Assert.*
import org.junit.Test

class ArtworkPolicyTest {
    @Test fun permitsHttpAndHttpsButNotLocalFilesCredentialsOrFragments() {
        assertEquals("https://img.test/a.png?token=secret", ArtworkPolicy.url("https://img.test/a.png?token=secret"))
        assertEquals("http://192.168.1.4/logo.png", ArtworkPolicy.url("http://192.168.1.4/logo.png"))
        listOf("file:///data/local", "content://test/a", "data:image/png;base64,abc",
            "https://user:pass@img.test/a", "https://img.test/a#fragment", " https://img.test/a",
            "https://img.test/a\n", "https://img.test/" + "a".repeat(8192)).forEach {
            assertNull(ArtworkPolicy.url(it))
        }
    }

    @Test fun keysAreScopedAndContainNoTokens() {
        val url = "https://img.test/a?token=private"
        val key = ArtworkPolicy.cacheKey("source1", url, 256)
        assertEquals(64, key.length)
        assertFalse(key.contains("private"))
        assertNotEquals(key, ArtworkPolicy.cacheKey("source2", url, 256))
        assertNotEquals(key, ArtworkPolicy.cacheKey("source1", url, 512))
    }

    @Test fun tmdbImagesExpireAfterTenMinutesOnlyForExactImageHost() {
        assertEquals(600_000L, ArtworkPolicy.cacheTtlMs("https://image.tmdb.org/t/p/w500/poster.jpg"))
        assertEquals(600_000L, ArtworkPolicy.cacheTtlMs("https://image.tmdb.org/t/p/w780/backdrop.jpg"))
        assertEquals(900_000L, ArtworkPolicy.cacheTtlMs("https://image.tmdb.org.other.test/logo.png"))
        assertEquals(900_000L, ArtworkPolicy.cacheTtlMs("https://img.test/logo.png"))
    }

    @Test fun boundsAndSampleAreCheckedBeforeDecoding() {
        assertEquals(4, ArtworkPolicy.sampleSize(1280, 720, 320))
        assertEquals(1, ArtworkPolicy.sampleSize(200, 300, 320))
        assertNull(ArtworkPolicy.sampleSize(8192, 8192, 320))
        assertNull(ArtworkPolicy.sampleSize(0, 100, 320))
        assertNull(ArtworkPolicy.sampleSize(400, 400, 1))
    }
    @Test fun xmltvIconsUseIndependentAddressesWithoutGuideCredentials() {
        val base = "https://epg.example.test/guide.xml?token=private".toHttpUrlOrNull()!!
        assertEquals("http://images.example.test/icon.png", ArtworkPolicy.xmltvIcon(base,
            "http://images.example.test/icon.png"))
        assertEquals("https://epg.example.test/logos/icon.png", ArtworkPolicy.xmltvIcon(base, "logos/icon.png"))
        assertNull(ArtworkPolicy.xmltvIcon(base, "https://user:pass@images.example.test/icon.png"))
        assertNull(ArtworkPolicy.xmltvIcon(base, "file:///tmp/icon.png"))
    }
}
