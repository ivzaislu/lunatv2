package app.lunatv.player.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Never expose token-bearing paths, userinfo or query strings in a list or title. */
internal fun guideFeedDisplayName(url: String, names: Map<String, String>): String =
    names[epgFeedScope(url)]?.takeIf { it.isNotBlank() }
        ?: url.toHttpUrlOrNull()?.host.orEmpty().ifBlank { "EPG" }
