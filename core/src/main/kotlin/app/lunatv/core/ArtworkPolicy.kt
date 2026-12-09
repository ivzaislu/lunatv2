package app.lunatv.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Artwork URLs may contain private query tokens. Never use them as log or persistent cache keys. */
object ArtworkPolicy {
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_SOURCE_PIXELS = 24_000_000L
    const val MAX_SOURCE_SIDE = 8192

    fun url(raw: String?): String? {
        if (raw.isNullOrBlank() || raw.length > 8192 || raw != raw.trim() ||
            raw.any { it.isISOControl() }) return null
        val parsed = raw.toHttpUrlOrNull() ?: return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null) return null
        return parsed.toString()
    }

    /** XMLTV icon references are independent image requests, not redirects of
     * the authenticated guide download. A declared HTTP icon is permitted even
     * in an HTTPS guide; no guide authentication headers are sent to it. */
    fun xmltvIcon(base: HttpUrl, raw: String?): String? {
        if (raw.isNullOrBlank() || raw.length > 8192 || raw.any(Char::isISOControl)) return null
        return base.resolve(raw.trim())?.toString()?.let(::url)
    }

    /** TMDB uses the same ten-minute RAM policy for metadata and images.
     * Other provider artwork keeps its existing fifteen-minute lifetime. */
    fun cacheTtlMs(url: String): Long =
        if (url.toHttpUrlOrNull()?.host == "image.tmdb.org") 600_000L else 900_000L

    fun cacheKey(scope: String, url: String, maxSide: Int): String =
        PlaylistIdentity.digest("artwork.v1", scope, url, maxSide.toString())

    /** Power-of-two sampling for BitmapFactory. Reject unreasonable original dimensions first. */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int? {
        if (width !in 1..MAX_SOURCE_SIDE || height !in 1..MAX_SOURCE_SIDE ||
            width.toLong() * height > MAX_SOURCE_PIXELS || maxSide !in 32..1024) return null
        var sample = 1
        val largest = maxOf(width, height)
        while ((largest + sample - 1) / sample > maxSide) sample *= 2
        return sample
    }
}
