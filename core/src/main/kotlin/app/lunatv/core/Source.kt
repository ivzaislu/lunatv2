package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

enum class SourceKind { M3U, XTREAM, STALKER, VPORTAL }
enum class MediaKind { LIVE, MOVIE, SERIES, EPISODE }

/** Stable identity is independent of the endpoint and credentials. */
data class Source(
    val id: String,
    val name: String,
    val kind: SourceKind,
    val enabled: Boolean = true,
    val loadLive: Boolean = kind != SourceKind.VPORTAL,
    val loadMovies: Boolean = true,
    val loadSeries: Boolean = true,
) {
    companion object {
        fun create(name: String, kind: SourceKind): Source {
            val label = name.trim()
            require(label.isNotEmpty() && label.length <= 120 && label.none { it.isISOControl() }) { "Invalid source name" }
            return Source(UUID.randomUUID().toString(), label, kind)
        }
    }
}

/** All connection fields are sensitive, including URL paths and query strings. */
class Connection(
    val endpoint: String,
    val username: String = "",
    val password: String = "",
    val mac: String = "",
    val portalKey: String = "",
    val userAgent: String = "",
) {
    override fun toString() = "Connection(redacted)"
}

object SourceInput {
    fun validate(kind: SourceKind, connection: Connection): Connection {
        val fields = listOf(connection.endpoint, connection.username, connection.password, connection.mac, connection.portalKey, connection.userAgent)
        require(fields.all { it.length <= 8192 && it.none { c -> c.isISOControl() } }) { "Invalid connection fields" }
        val url = connection.endpoint.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid HTTP URL")
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null) { "Invalid HTTP URL" }
        val mac = connection.mac.trim().uppercase()
        when (kind) {
            SourceKind.M3U -> Unit
            SourceKind.XTREAM -> require(connection.username.isNotBlank() && connection.password.isNotEmpty()) { "Missing Xtream credentials" }
            SourceKind.STALKER -> require(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}").matches(mac)) { "Invalid MAC" }
            SourceKind.VPORTAL -> {
                require(connection.portalKey.isNotEmpty() && connection.portalKey.length <= 1024 &&
                    connection.portalKey.none { it.isWhitespace() || it == '[' || it == ']' }) { "Invalid portal key" }
                require(url.query == null) { "Invalid portal endpoint" }
            }
        }
        val endpoint = if (kind == SourceKind.VPORTAL && !url.encodedPath.endsWith("/"))
            url.newBuilder().addPathSegment("").build().toString() else url.toString()
        return Connection(endpoint, connection.username, connection.password, mac, connection.portalKey, connection.userAgent)
    }
}
