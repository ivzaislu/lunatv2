package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ConnectionLinks {
    fun vportal(link: String): Connection {
        require(link.length <= 8192 && link.none { it.isISOControl() })
        val value = link.replace('\u00a0', ' ').trim().replace("http\\://", "http://").replace("https\\://", "https://")
        val prefix = "portal::[key:"
        require(value.startsWith(prefix))
        val end = value.indexOf(']', prefix.length)
        require(end > prefix.length)
        val address = value.substring(end + 1)
        require(address.none { it.isWhitespace() })
        return SourceInput.validate(SourceKind.VPORTAL, Connection(address, portalKey = value.substring(prefix.length, end)))
    }
    fun xtream(link: String): Connection {
        require(link.length <= 8192 && link.none { it.isISOControl() })
        val url = link.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid Xtream link")
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
        require(url.pathSegments.last() in setOf("get.php", "player_api.php"))
        require(url.queryParameterValues("username").size == 1 && url.queryParameterValues("password").size == 1)
        val server = url.newBuilder().removePathSegment(url.pathSegments.lastIndex).query(null).build().toString()
        return SourceInput.validate(SourceKind.XTREAM, Connection(server, url.queryParameter("username").orEmpty(), url.queryParameter("password").orEmpty()))
    }
}
