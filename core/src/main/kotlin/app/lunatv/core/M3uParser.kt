package app.lunatv.core

import java.io.IOException
import java.io.Reader
import java.net.URLDecoder
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class M3uFailure { INVALID_HEADER, HLS_MANIFEST, LINE_LIMIT, INPUT_LIMIT, ENTRY_LIMIT, ATTRIBUTE_LIMIT, IO }
class M3uParseException(val reason: M3uFailure) : IOException(reason.name)

data class M3uLimits(
    val maxLineChars: Int = 16_384,
    val maxInputChars: Long = 32L * 1024 * 1024,
    val maxEntries: Int = 100_000,
    val maxAttributes: Int = 64
) {
    init { require(maxLineChars > 0 && maxInputChars > 0 && maxEntries > 0 && maxAttributes > 0) }
}
class M3uCatchup(val type: String?, val sourceTemplate: String?, val days: Int?, val correction: String?) {
    override fun toString() = "M3uCatchup(redacted)"
}
class M3uHeader(val epgUrls: List<String>, val attributes: Map<String, String>) {
    override fun toString() = "M3uHeader(redacted)"
}
class M3uChannel(
    val name: String, val url: String, val group: String?, val tvgId: String?, val tvgName: String?,
    val logo: String?, val number: String?, val headers: Map<String, String>,
    val catchup: M3uCatchup, val attributes: Map<String, String>
) {
    override fun toString() = "M3uChannel(redacted)"
}
class M3uParseResult(val header: M3uHeader, val entries: Int, val skipped: Int, val unsupported: Int) {
    override fun toString() = "M3uParseResult(redacted)"
}

/** Reader is caller-owned. Call off the main thread. Callbacks are staging output: publish only
 * after successful EOF, because a later HLS tag, I/O failure or size limit invalidates the import.
 * Limits count decoded characters; the transport must additionally limit bytes and timeouts. */
object M3uParser {
    fun parse(
        source: Reader,
        baseUrl: String? = null,
        limits: M3uLimits = M3uLimits(),
        checkCanceled: () -> Unit = {},
        onEntry: (M3uChannel) -> Unit
    ): M3uParseResult {
        val buffer = CharArray(8192)
        var cursor = 0
        var end = 0
        var eof = false
        fun nextChar(): Int {
            while (cursor == end && !eof) {
                checkCanceled()
                val read = try { source.read(buffer, 0, buffer.size) }
                    catch (_: IOException) { throw M3uParseException(M3uFailure.IO) }
                cursor = 0
                end = read.coerceAtLeast(0)
                eof = read < 0
            }
            return if (eof) -1 else buffer[cursor++].code
        }
        val base = baseUrl?.toHttpUrlOrNull()
        var consumed = 0L
        fun nextLine(): String? {
            checkCanceled()
            val text = StringBuilder()
            while (true) {
                val code = nextChar()
                if (code < 0) return text.toString().takeIf { it.isNotEmpty() }
                consumed++
                if (consumed > limits.maxInputChars) throw M3uParseException(M3uFailure.INPUT_LIMIT)
                if (consumed % 1024L == 0L) checkCanceled()
                if (code == 10 || code == 13) return text.toString()
                if (text.length >= limits.maxLineChars) throw M3uParseException(M3uFailure.LINE_LIMIT)
                text.append(code.toChar())
            }
        }
        var root: Map<String, String>? = null
        var header: M3uHeader? = null
        var pending: Item? = null
        var unsupportedBefore = false
        var accepted = 0
        var skipped = 0
        var unsupported = 0
        while (true) {
            var line = nextLine()?.trim() ?: break
            if (root == null) line = line.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) continue
            if (root == null) {
                if (!line.startsWith("#EXTM3U", true) || (line.length > 7 && !line[7].isWhitespace()))
                    throw M3uParseException(M3uFailure.INVALID_HEADER)
                root = attributes(line.substring(7), limits) ?: throw M3uParseException(M3uFailure.INVALID_HEADER)
                val guides = linkedSetOf<String>()
                for (key in listOf("url-tvg", "x-tvg-url", "tvg-url")) {
                    for (candidate in root[key].orEmpty().split(',')) {
                        http(candidate.trim(), base)?.let { if (guides.size < 32) guides.add(it) }
                    }
                }
                header = M3uHeader(guides.toList(), root.toMap())
                continue
            }
            val globals = root ?: throw M3uParseException(M3uFailure.INVALID_HEADER)
            when {
                line.startsWith("#EXT-X-", true) -> throw M3uParseException(M3uFailure.HLS_MANIFEST)
                line.startsWith("#EXTINF:", true) -> {
                    if (pending != null) { skipped++; if (pending.unsupported) unsupported++ }
                    val body = line.substring(8)
                    val separator = separator(body)
                    val attrs = if (separator >= 0) attributes(body.substring(0, separator), limits) else null
                    pending = if (attrs == null) Item("", emptyMap(), invalid = true)
                        else Item(body.substring(separator + 1).trim(), attrs)
                    if (unsupportedBefore) pending.unsupported = true
                    unsupportedBefore = false
                }
                line.startsWith("#EXTGRP:", true) -> pending?.group = line.substring(8).trim().takeIf { it.isNotEmpty() }
                line.startsWith("#EXTVLCOPT:", true) -> pending?.let { item ->
                    val option = line.substring(11)
                    val key = option.substringBefore('=').trim().lowercase(Locale.ROOT)
                    val value = option.substringAfter('=', "").trim()
                    val name = when (key) {
                        "http-user-agent" -> "User-Agent"
                        "http-referrer", "http-referer" -> "Referer"
                        "http-origin" -> "Origin"
                        "http-cookie" -> "Cookie"
                        else -> null
                    }
                    if (name != null) {
                        if (headerValue(value)) item.headers[name] = value else item.invalid = true
                    } else if (key.startsWith("http-")) item.unsupported = true
                }
                line.startsWith("#EXTHTTP:", true) || line.startsWith("#KODIPROP:", true) -> {
                    // Unsupported request/DRM metadata must not silently become a playable entry.
                    if (pending == null) unsupportedBefore = true
                    else pending.unsupported = true
                }
                line.startsWith("#") -> Unit
                else -> {
                    val item = pending ?: line.substringBefore('|').toHttpUrlOrNull()?.let { Item("", emptyMap()) }
                    pending = null
                    if (unsupportedBefore) {
                        unsupportedBefore = false
                        skipped++; unsupported++
                        continue
                    }
                    if (item == null) { skipped++; continue }
                    if (item.unsupported) { skipped++; unsupported++; continue }
                    if (item.invalid) { skipped++; continue }
                    val parts = line.split('|', limit = 2)
                    val url = http(parts[0], base)
                    if (url == null) { skipped++; continue }
                    val headers = linkedMapOf<String, String>()
                    fun addAttrs(values: Map<String, String>) {
                        for ((key, name) in listOf("user-agent" to "User-Agent", "http-user-agent" to "User-Agent",
                            "http-referrer" to "Referer", "http-referer" to "Referer", "http-origin" to "Origin")) {
                            values[key]?.let { if (headerValue(it)) headers[name] = it else item.invalid = true }
                        }
                    }
                    addAttrs(globals)
                    addAttrs(item.attrs)
                    headers.putAll(item.headers)
                    if (parts.size == 2) {
                        for (pair in parts[1].split('&')) {
                            val key = pair.substringBefore('=').trim().lowercase(Locale.ROOT)
                            val name = when (key) {
                                "user-agent" -> "User-Agent"
                                "referer", "referrer" -> "Referer"
                                "origin" -> "Origin"
                                "cookie" -> "Cookie"
                                "authorization" -> "Authorization"
                                else -> null
                            }
                            if (name == null || '=' !in pair) { item.unsupported = true; break }
                            val value = try { URLDecoder.decode(pair.substringAfter('='), "UTF-8") }
                                catch (_: IllegalArgumentException) { item.invalid = true; break }
                            if (!headerValue(value)) { item.invalid = true; break }
                            headers[name] = value
                        }
                    }
                    if (item.invalid || item.unsupported) {
                        skipped++
                        if (item.unsupported) unsupported++
                        continue
                    }
                    if (accepted >= limits.maxEntries) throw M3uParseException(M3uFailure.ENTRY_LIMIT)
                    fun attr(key: String) = item.attrs[key]?.takeIf { it.isNotBlank() }
                    fun inherited(vararg keys: String): String? =
                        keys.firstNotNullOfOrNull { attr(it) } ?: keys.firstNotNullOfOrNull { globals[it]?.takeIf(String::isNotBlank) }
                    val depthKeys = listOf("catchup-days", "timeshift", "tvg-rec")
                    val depthKey = depthKeys.firstOrNull { attr(it) != null }
                        ?: depthKeys.firstOrNull { !globals[it].isNullOrBlank() }
                    val days = depthKey?.let { inherited(it) }?.toIntOrNull()?.takeIf { it in 0..365 }
                    val archiveTemplate = inherited("catchup-source")
                    val archiveMode = inherited("catchup", "catchup-type")
                        ?: "shift".takeIf { depthKey == "timeshift" && archiveTemplate == null }
                    val title = item.title.takeIf { it.isNotBlank() } ?: attr("tvg-name") ?: ""
                    val channel = M3uChannel(title, url, attr("group-title") ?: item.group, attr("tvg-id"), attr("tvg-name"),
                        (attr("tvg-logo") ?: attr("logo"))?.let { http(it, base) },
                        attr("tvg-chno") ?: attr("channel-number") ?: attr("tvg-num"), headers.toMap(),
                        M3uCatchup(archiveMode, archiveTemplate, days, inherited("catchup-correction")),
                        item.attrs.toMap())
                    checkCanceled()
                    onEntry(channel)
                    accepted++
                }
            }
        }
        if (pending != null) {
            skipped++
            if (pending.unsupported) unsupported++
        }
        return M3uParseResult(header ?: throw M3uParseException(M3uFailure.INVALID_HEADER), accepted, skipped, unsupported)
    }

    private class Item(
        val title: String, val attrs: Map<String, String>, var invalid: Boolean = false,
        var unsupported: Boolean = false, var group: String? = null,
        val headers: MutableMap<String, String> = linkedMapOf()
    )

    private fun headerValue(value: String) = value.isNotEmpty() && value.all { it.code in 32..126 }
    private fun http(value: String, base: HttpUrl?): String? {
        if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() }) return null
        val parsed = value.toHttpUrlOrNull() ?: base?.resolve(value) ?: return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null) return null
        return parsed.toString()
    }

    private fun separator(text: String): Int {
        var quote: Char? = null
        var escaped = false
        for ((index, char) in text.withIndex()) {
            if (escaped) { escaped = false; continue }
            if (quote != null && char == '\\') { escaped = true; continue }
            if (quote != null) { if (char == quote) quote = null }
            else if (char == '"' || char == '\'') quote = char
            else if (char == ',') return index
        }
        return -1
    }

    private fun attributes(text: String, limits: M3uLimits): Map<String, String>? {
        val values = linkedMapOf<String, String>()
        var cursor = 0
        var count = 0
        while (cursor < text.length) {
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
            val keyStart = cursor
            while (cursor < text.length && !text[cursor].isWhitespace() && text[cursor] != '=') cursor++
            val key = text.substring(keyStart, cursor).lowercase(Locale.ROOT)
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
            if (cursor >= text.length) break
            if (text[cursor] != '=') continue
            cursor++
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
            val value = StringBuilder()
            if (cursor < text.length && (text[cursor] == '"' || text[cursor] == '\'')) {
                val closing = text[cursor++]
                var closed = false
                while (cursor < text.length) {
                    var char = text[cursor++]
                    if (char == closing) { closed = true; break }
                    if (char == '\\' && cursor < text.length && (text[cursor] == closing || text[cursor] == '\\')) char = text[cursor++]
                    value.append(char)
                }
                if (!closed) return null
            } else {
                while (cursor < text.length && !text[cursor].isWhitespace()) value.append(text[cursor++])
            }
            if (++count > limits.maxAttributes) throw M3uParseException(M3uFailure.ATTRIBUTE_LIMIT)
            if (key.isEmpty() || key.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) return null
            values[key] = value.toString()
        }
        return values
    }
}
