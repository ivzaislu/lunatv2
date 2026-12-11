package app.lunatv.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A locally resolvable archive is not proof that the provider still has the recording. */
enum class CatchupUnavailable {
    NO_METADATA, UNKNOWN_DEPTH, OUTSIDE_WINDOW, NOT_FINISHED, UNSUPPORTED_MODE,
    INVALID_TEMPLATE, INVALID_TIME, UNSAFE_URL
}

sealed interface CatchupResult {
    class Ready(val url: String, val programmeStartMs: Long, val programmeEndMs: Long,
                val sameOrigin: Boolean, val serverSeek: Boolean = false,
                val serverSeekStepMs: Long = 1000L) : CatchupResult {
        override fun toString() = "CatchupResult.Ready(redacted)"
    }
    data class Unavailable(val reason: CatchupUnavailable) : CatchupResult
}

/** Pure M3U archive URL policy. No network, Android, persistence or player side effects. */
object M3uCatchupResolver {
    private const val DAY_MS = 86_400_000L
    private const val MAX_URL = 16_384
    private val token = Regex("\\$?\\{([^{}]+)\\}")
    private val correctionPattern = Regex("[+-]?[0-9]{1,2}(?:\\.[0-9]{1,3})?")
    private val supportedModes = setOf("", "default", "append", "shift", "fs", "flussonic", "xc", "vod", "archive", "timeshift")
    private val dateTokens = mapOf("Y" to "yyyy", "m" to "MM", "d" to "dd",
        "H" to "HH", "M" to "mm", "S" to "ss")

    /** Only static URL templates can reuse a validation result after retention
     * has been checked for the current time. Implicit shift contains lutc. */
    fun hasStaticArchiveUrl(metadata: M3uCatchup): Boolean {
        val mode = metadata.type?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val explicit = metadata.sourceTemplate?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit == null) return mode in setOf("fs", "flussonic", "xc", "vod", "archive")
        if (mode !in supportedModes) return false
        if (mode == "timeshift" && !token.containsMatchIn(explicit)) return false
        return token.findAll(explicit).all {
            val name = it.groupValues[1]
            name in setOf("utc", "start", "utcend", "end", "duration", "catchup-id") ||
                name in dateTokens || name.startsWith("duration:")
        }
    }

    /** Channel-level advertised support, independent of programme timestamps.
     * This is a bookmark hint only; the resolver still validates the real
     * programme, template, recording ID and retention before playback. */
    fun advertisesArchive(metadata: M3uCatchup): Boolean {
        val mode = metadata.type?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (mode !in supportedModes || (metadata.days == null || metadata.days !in 1..365)) return false
        val template = metadata.sourceTemplate?.trim()?.takeIf { it.isNotEmpty() }
        return mode !in setOf("default", "append") || template != null
    }

    private fun unavailable(reason: CatchupUnavailable) = CatchupResult.Unavailable(reason)

    /** EPG timestamps include the displayed guide shift. Undo that shift and the
     * provider's catchup-correction for URL generation, not for eligibility.
     * Only finished programmes entirely inside the advertised archive are offered.
     * A missing retention period is deliberately not guessed.
     */
    fun resolve(liveUrl: String, metadata: M3uCatchup, startMs: Long, endMs: Long,
                nowMs: Long, epgShiftMinutes: Int = 0, offsetMs: Long = 0,
                catchupId: String? = null): CatchupResult {
        val mode = metadata.type?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val explicit = metadata.sourceTemplate?.trim()?.takeIf { it.isNotEmpty() }
        val days = metadata.days
        if (mode in setOf("none", "off", "disabled", "0") || days == 0 ||
            (mode.isEmpty() && explicit == null && days == null))
            return unavailable(CatchupUnavailable.NO_METADATA)
        if (mode !in supportedModes)
            return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
        if (days == null || days !in 1..365) return unavailable(CatchupUnavailable.UNKNOWN_DEPTH)
        if (startMs < 0 || endMs <= startMs || nowMs < 0 || epgShiftMinutes !in -1440..1440)
            return unavailable(CatchupUnavailable.INVALID_TIME)
        if (endMs > nowMs) return unavailable(CatchupUnavailable.NOT_FINISHED)
        if (startMs < (nowMs - days * DAY_MS).coerceAtLeast(0))
            return unavailable(CatchupUnavailable.OUTSIDE_WINDOW)

        // Server seek deliberately requires a precise, absolute seconds token.
        // Date-only and coarse offset templates may round to a different instant.
        val durationMs = endMs - startMs
        if (offsetMs < 0 || offsetMs >= durationMs || offsetMs % 1000L != 0L ||
            (offsetMs > 0 && durationMs - offsetMs < 1000L))
            return unavailable(CatchupUnavailable.INVALID_TIME)
        val correction = metadata.correction?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (!correctionPattern.matches(it)) return unavailable(CatchupUnavailable.INVALID_TIME)
            val hours = it.toDoubleOrNull() ?: return unavailable(CatchupUnavailable.INVALID_TIME)
            if (hours !in -12.0..14.0) return unavailable(CatchupUnavailable.INVALID_TIME)
            Math.round(hours * 3600.0)
        } ?: 0L
        val shift = epgShiftMinutes * 60L + correction
        val start = (startMs + offsetMs) / 1000L - shift
        val duration = (durationMs - offsetMs) / 1000L
        val now = nowMs / 1000L
        if (start !in 0..(Long.MAX_VALUE / 1000L) || duration <= 0 || start > Long.MAX_VALUE - duration)
            return unavailable(CatchupUnavailable.INVALID_TIME)
        val end = start + duration
        val live = safeUrl(liveUrl) ?: return unavailable(CatchupUnavailable.UNSAFE_URL)
        // OTT-style explicit archive and timeshift modes are not aliases for SIPTV shift.
        // A literal alternate HTTP base is permitted; a time template is validated by
        // the existing template path below. Never try alternative endpoints on the network.
        if (mode in setOf("archive", "timeshift") &&
            (explicit == null || (!explicit.startsWith("?") && !explicit.startsWith("&") && !token.containsMatchIn(explicit)))) {
            val base = if (explicit == null) live else safeUrl(explicit)
                ?: return unavailable(CatchupUnavailable.UNSAFE_URL)
            if (live.isHttps && !base.isHttps) return unavailable(CatchupUnavailable.UNSAFE_URL)
            val serverSeek = startMs % 1000L == 0L && durationMs >= 2000L
            if (offsetMs > 0L && !serverSeek) return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
            val builder = base.newBuilder()
            if (mode == "archive") {
                builder.setQueryParameter("archive", start.toString())
                builder.setQueryParameter("archive_end", end.toString())
            } else {
                builder.setQueryParameter("timeshift", start.toString())
                builder.setQueryParameter("timenow", now.toString())
            }
            val archive = builder.build()
            if (archive.toString().length > MAX_URL || archive == live)
                return unavailable(CatchupUnavailable.UNSAFE_URL)
            val sameOrigin = live.scheme == archive.scheme && live.host == archive.host && live.port == archive.port
            return CatchupResult.Ready(archive.toString(), startMs, endMs, sameOrigin, serverSeek)
        }
        val resolvedMode = if (mode.isEmpty()) {
            when {
                explicit == null -> "shift" // Declared positive retention, legacy query convention.
                explicit.startsWith("?") || explicit.startsWith("&") -> "append"
                else -> "default"
            }
        } else if (mode in setOf("fs", "flussonic", "xc", "archive", "timeshift")) {
            if (explicit == null) (if (mode == "xc") "xc" else "flussonic")
            else if (explicit.startsWith("?") || explicit.startsWith("&")) "append" else "default"
        } else if (mode == "vod") {
            // A VOD recording is a separate media resource, not a server-side
            // timeshift session. A complete HTTP(S) time template is required.
            "default"
        } else mode

        // Derive only documented, finite DVR endpoints. Never use an unbounded
        // timeshift stream for a finished EPG programme. Preserve the encoded
        // stream path and query verbatim through the HTTP URL builder.
        if (resolvedMode == "flussonic") {
            val serverSeek = startMs % 1000L == 0L && durationMs >= 2000L
            if (offsetMs > 0L && !serverSeek) return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
            val archive = flussonicArchive(live, start, duration)
                ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            if (archive.toString().length > MAX_URL || archive == live)
                return unavailable(CatchupUnavailable.UNSAFE_URL)
            return CatchupResult.Ready(archive.toString(), startMs, endMs, true, serverSeek)
        }
        if (resolvedMode == "xc") {
            // The common Xtream route uses minute precision. Reject unaligned
            // boundaries instead of silently shifting the recording or extending it.
            if (startMs % 1000L != 0L || start % 60L != 0L ||
                durationMs % 60_000L != 0L || offsetMs % 60_000L != 0L)
                return unavailable(CatchupUnavailable.INVALID_TIME)
            val archive = xtreamArchive(live, start, duration)
                ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            if (archive.toString().length > MAX_URL || archive == live)
                return unavailable(CatchupUnavailable.UNSAFE_URL)
            return CatchupResult.Ready(archive.toString(), startMs, endMs, true,
                durationMs >= 120_000L, 60_000L)
        }
        val template = when (resolvedMode) {
            "default" -> explicit ?: if (mode == "vod") "{catchup-id}" else return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            "append" -> explicit ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            "shift" -> explicit ?: "?utc={utc}&lutc={lutc}"
            else -> return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
        }
        if (template.length > MAX_URL || template.any { it.isWhitespace() || it.isISOControl() || it == '|' || it == '\\' || it == '#' })
            return unavailable(CatchupUnavailable.INVALID_TEMPLATE)

        val idTokens = token.findAll(template).any { it.groupValues[1] == "catchup-id" }
        val directId = mode == "vod" && token.matchEntire(template)?.groupValues?.get(1) == "catchup-id"
        // XMLTV identifiers are untrusted. Only a whole VOD URL may contain
        // URL punctuation. Embedded IDs are restricted to one safe token;
        // never allow an identifier to choose the scheme or authority.
        if (idTokens) {
            val value = catchupId ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            if (directId) {
                val archive = safeUrl(value) ?: return unavailable(CatchupUnavailable.UNSAFE_URL)
                if (offsetMs != 0L) return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
                if (live.isHttps && !archive.isHttps) return unavailable(CatchupUnavailable.UNSAFE_URL)
                if (archive == live) return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
                val sameOrigin = live.scheme == archive.scheme && live.host == archive.host && live.port == archive.port
                return CatchupResult.Ready(archive.toString(), startMs, endMs, sameOrigin, false)
            }
            if (!value.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._~-]{0,1023}")))
                return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            if (resolvedMode == "default") {
                val schemeEnd = template.indexOf("://")
                if (schemeEnd < 0) return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
                val authorityEnd = template.indexOfAny(charArrayOf('/', '?'), schemeEnd + 3)
                if (authorityEnd < 0 || token.findAll(template).any {
                    it.groupValues[1] == "catchup-id" && it.range.first < authorityEnd
                }) return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            }
        }
        val serverSeek = mode != "vod" && !idTokens && startMs % 1000L == 0L && durationMs >= 2000L &&
            token.findAll(template).any { it.groupValues[1] in setOf("utc", "start") }
        if (offsetMs > 0 && !serverSeek) return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
        var hasStart = false
        var unsupported = false
        val rendered = token.replace(template) { match ->
            val name = match.groupValues[1]
            val part = name.substringBefore(':')
            val units = name.substringAfter(':', "")
            val value = when {
                name == "utc" || name == "start" -> { hasStart = true; start.toString() }
                name == "utcend" || name == "end" -> end.toString()
                name == "lutc" || name == "now" || name == "timestamp" -> now.toString()
                name == "duration" -> duration.toString()
                name == "catchup-id" -> { hasStart = true; catchupId }
                name in dateTokens -> {
                    hasStart = true
                    SimpleDateFormat(dateTokens.getValue(name), Locale.ROOT).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.format(Date(start * 1000L))
                }
                (part == "duration" || part == "offset") && units.isNotEmpty() -> {
                    val divisor = units.toLongOrNull()?.takeIf { it > 0 && units.all { c -> c in '0'..'9' } }
                    if (divisor == null) null else {
                        if (part == "offset") hasStart = true
                        ((if (part == "duration") duration else (now - start).coerceAtLeast(0)) / divisor).toString()
                    }
                }
                else -> null
            }
            if (value == null) { unsupported = true; "" } else value
        }
        if (!hasStart || unsupported || rendered.any { it == '{' || it == '}' || it == '$' })
            return unavailable(CatchupUnavailable.INVALID_TEMPLATE)

        val candidate = if (resolvedMode == "default") {
            rendered
        } else {
            // Append modes accept query suffixes only, preserving existing authentication parameters.
            if (rendered.firstOrNull() !in listOf('?', '&') || rendered.length <= 1)
                return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            live.toString() + (if (live.encodedQuery == null) "?" else "&") + rendered.drop(1)
        }
        val archive = safeUrl(candidate) ?: return unavailable(CatchupUnavailable.UNSAFE_URL)
        if (live.isHttps && !archive.isHttps) return unavailable(CatchupUnavailable.UNSAFE_URL)
        if (archive == live) return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
        val sameOrigin = live.scheme == archive.scheme && live.host == archive.host && live.port == archive.port
        return CatchupResult.Ready(archive.toString(), startMs, endMs, sameOrigin, serverSeek)
    }

    private fun xtreamArchive(live: HttpUrl, start: Long, duration: Long): HttpUrl? {
        val parts = live.encodedPathSegments
        val credentials = when {
            parts.size == 4 && parts.first() == "live" -> parts.drop(1)
            parts.size == 3 -> parts
            else -> return null
        }
        val decoded = live.pathSegments.takeLast(3)
        if (decoded.any { it.isBlank() || it.any { c -> c.isISOControl() || c == '/' || c == '\\' } })
            return null
        val stream = credentials[2]
        if (!stream.matches(Regex("[0-9]+(?:[.](?:ts|m3u8))?"))) return null
        val date = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(start * 1000L))
        return live.newBuilder().encodedPath("/timeshift/" + credentials[0] + "/" +
            credentials[1] + "/" + duration / 60L + "/" + date + "/" + stream).build()
    }

    private fun flussonicArchive(live: HttpUrl, start: Long, duration: Long): HttpUrl? {
        // Use the canonical archive manifest for index, retain mono/video
        // selection, fMP4 packaging and DASH where the live endpoint specifies it.
        val parts = live.encodedPathSegments
        if (parts.size < 2 || parts.dropLast(1).any { it.isEmpty() }) return null
        val suffix = parts.last()
        val stem = when {
            suffix == "index.m3u8" -> "archive-$start-$duration.m3u8"
            suffix == "index.fmp4.m3u8" -> "archive-$start-$duration.fmp4.m3u8"
            suffix == "index.mpd" -> "archive-$start-$duration.mpd"
            suffix == "mpegts" || suffix == "mpegts.ts" -> "archive-$start-$duration.ts"
            suffix == "mono.m3u8" || suffix == "video.m3u8" ||
                suffix.matches(Regex("video[1-9][0-9]*\\.m3u8")) ->
                suffix.removeSuffix(".m3u8") + "-$start-$duration.m3u8"
            else -> return null
        }
        return live.newBuilder().setEncodedPathSegment(parts.lastIndex, stem).build()
    }

    private fun safeUrl(raw: String): HttpUrl? {
        if (raw.length !in 1..MAX_URL || raw.any {
                it.isWhitespace() || it.isISOControl() || it == '|' || it == '\\' || it == '{' || it == '}'
            }) return null
        if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        return url.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }
    }
}
