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
                val sameOrigin: Boolean, val serverSeek: Boolean = false) : CatchupResult {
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
    private val dateTokens = mapOf("Y" to "yyyy", "m" to "MM", "d" to "dd",
        "H" to "HH", "M" to "mm", "S" to "ss")

    private fun unavailable(reason: CatchupUnavailable) = CatchupResult.Unavailable(reason)

    /** EPG timestamps include the displayed guide shift. Undo that shift and the
     * provider's catchup-correction for URL generation, not for eligibility.
     * Only finished programmes entirely inside the advertised archive are offered.
     * A missing retention period is deliberately not guessed.
     */
    fun resolve(liveUrl: String, metadata: M3uCatchup, startMs: Long, endMs: Long,
                nowMs: Long, epgShiftMinutes: Int = 0, offsetMs: Long = 0): CatchupResult {
        val mode = metadata.type?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val explicit = metadata.sourceTemplate?.trim()?.takeIf { it.isNotEmpty() }
        val days = metadata.days
        if (mode in setOf("none", "off", "disabled", "0") || days == 0 ||
            (mode.isEmpty() && explicit == null && days == null))
            return unavailable(CatchupUnavailable.NO_METADATA)
        if (mode !in setOf("", "default", "append", "shift"))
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
        val resolvedMode = if (mode.isEmpty()) {
            when {
                explicit == null -> return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
                explicit.startsWith("?") || explicit.startsWith("&") -> "append"
                else -> "default"
            }
        } else mode
        val template = when (resolvedMode) {
            "default" -> explicit ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            "append" -> explicit ?: return unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            "shift" -> explicit ?: "?utc={utc}&lutc={lutc}"
            else -> return unavailable(CatchupUnavailable.UNSUPPORTED_MODE)
        }
        if (template.length > MAX_URL || template.any { it.isWhitespace() || it.isISOControl() || it == '|' || it == '\\' || it == '#' })
            return unavailable(CatchupUnavailable.INVALID_TEMPLATE)

        val serverSeek = startMs % 1000L == 0L && durationMs >= 2000L &&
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

    private fun safeUrl(raw: String): HttpUrl? {
        if (raw.length !in 1..MAX_URL || raw.any {
                it.isWhitespace() || it.isISOControl() || it == '|' || it == '\\' || it == '{' || it == '}'
            }) return null
        if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        return url.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }
    }
}
