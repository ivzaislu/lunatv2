package app.lunatv.player.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Never expose token-bearing paths, userinfo or query strings in a list or title. */
internal fun guideFeedDisplayName(url: String, names: Map<String, String>): String =
    names[epgFeedScope(url)]?.takeIf { it.isNotBlank() }
        ?: guideFeedHost(url)

/** Safe host only: do not display a possibly credential-bearing path or query. */
internal fun guideFeedHost(url: String): String =
    url.toHttpUrlOrNull()?.host.orEmpty().ifBlank { "EPG" }
