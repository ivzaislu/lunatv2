package app.lunatv.player.data

import app.lunatv.core.*
import org.json.JSONObject

/** Versioned descriptive title envelope in the existing library row.
 * The record-separator prefix could never occur in a legacy title (control
 * characters were stripped). No migration, no raw provider route. */
private const val PREFIX = "\u001eLUNA_VOD1:"
private val HASH = Regex("[0-9a-f]{64}")
private val EPISODE = Regex("[0-9a-f]{64}:[1-9][0-9]{0,5}:[0-9a-f]{64}")
private fun supported(key: LibraryKey) = when (key.kind) {
    MediaKind.MOVIE, MediaKind.SERIES -> HASH.matches(key.mediaId)
    MediaKind.EPISODE -> EPISODE.matches(key.mediaId)
    else -> false
}
private fun hint(value: String?) = value?.takeIf {
    it.length in 1..512 && it.none(Char::isISOControl) && !it.contains("://")
}
private fun group(value: String?) = value?.takeIf(HASH::matches)
internal fun LibraryItem.withLookupFrom(old: LibraryItem?): LibraryItem =
    if (old == null || old.key != key || !supported(key)) this else copy(
        lookupTitle = hint(lookupTitle) ?: hint(old.lookupTitle),
        lookupCategoryId = group(lookupCategoryId) ?: group(old.lookupCategoryId))

internal fun encodeLibraryTitle(item: LibraryItem): String {
    val title = item.title.take(512).filterNot(Char::isISOControl)
    val lookup = hint(item.lookupTitle)
    val category = group(item.lookupCategoryId)
    if (!supported(item.key) || lookup == null && category == null) return title
    return PREFIX + JSONObject().put("title", title).apply {
        lookup?.let { put("lookup", it) }
        category?.let { put("category", it) }
    }.toString()
}
internal fun decodeLibraryTitle(key: LibraryKey, raw: String): LibraryItem {
    if (!supported(key) || !raw.startsWith(PREFIX)) return LibraryItem(key, raw)
    return runCatching {
        require(raw.length <= 8192)
        val data = JSONObject(raw.removePrefix(PREFIX))
        LibraryItem(key, data.getString("title").take(512).filterNot(Char::isISOControl),
            hint(data.optString("lookup")), group(data.optString("category")))
    }.getOrElse { LibraryItem(key, "") }
}
