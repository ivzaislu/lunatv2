package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

enum class SourceKind { M3U, XTREAM, STALKER, VPORTAL }
enum class MediaKind { LIVE, MOVIE, SERIES, EPISODE }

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
        fun create(name: String, kind: SourceKind) = Source(UUID.randomUUID().toString(), SourceInput.name(name), kind)
    }
}

class Connection(
    val endpoint: String,
    val username: String = "",
    val password: String = "",
    val mac: String = "",
    val portalKey: String = "",
    val userAgent: String = "",
    val epgUrl: String = "",
    val serial: String = "",
    val deviceId: String = "",
    val deviceId2: String = "",
    val signature: String = "",
    val liveFormat: String = "AUTO",
    val epgShiftMinutes: Int = 0,
) {
    override fun toString() = "Connection(redacted)"
}

object SourceInput {
    fun name(value: String): String = value.trim().also {
        require(it.isNotEmpty() && it.length <= 120 && it.none { c -> c.isISOControl() }) { "Invalid source name" }
    }
    fun selection(source: Source, live: Boolean, movies: Boolean, series: Boolean): Source {
        val actualLive = live && source.kind != SourceKind.VPORTAL
        val portal = source.kind == SourceKind.VPORTAL
        val actualMovies = (movies || portal && series) && source.kind != SourceKind.M3U
        val actualSeries = (series || portal && movies) && source.kind != SourceKind.M3U
        require(actualLive || actualMovies || actualSeries) { "Select content" }
        return source.copy(loadLive = actualLive, loadMovies = actualMovies, loadSeries = actualSeries)
    }
    fun validate(kind: SourceKind, connection: Connection): Connection {
        val fields = listOf(connection.endpoint, connection.username, connection.password, connection.mac,
            connection.portalKey, connection.userAgent, connection.epgUrl, connection.serial,
            connection.deviceId, connection.deviceId2, connection.signature)
        require(fields.all { it.length <= 8192 && it.none { c -> c.isISOControl() } }) { "Invalid connection fields" }
        val url = connection.endpoint.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid HTTP URL")
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null) { "Invalid HTTP URL" }
        val mac = connection.mac.trim().uppercase()
        require(connection.liveFormat in setOf("AUTO", "TS", "HLS"))
        require(connection.epgShiftMinutes in -1440..1440)
        val epg = connection.epgUrl.trim()
        if (epg.isNotEmpty()) {
            val guide = epg.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid EPG URL")
            require(guide.username.isEmpty() && guide.password.isEmpty() && guide.fragment == null)
        }
        when (kind) {
            SourceKind.M3U -> Unit
            SourceKind.XTREAM -> require(connection.username.isNotBlank() && connection.password.isNotEmpty()) { "Missing Xtream credentials" }
            SourceKind.STALKER -> require(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}").matches(mac)) { "Invalid MAC" }
            SourceKind.VPORTAL -> {
                require(connection.portalKey.isNotEmpty() && connection.portalKey.length <= 1024 &&
                    connection.portalKey.none { it.isWhitespace() || it == '[' || it == ']' }) { "Invalid portal key" }
                require(url.query == null)
            }
        }
        val endpoint = if (kind == SourceKind.VPORTAL && !url.encodedPath.endsWith("/"))
            url.newBuilder().addPathSegment("").build().toString() else url.toString()
        val stalker = kind == SourceKind.STALKER
        val login = stalker || kind == SourceKind.XTREAM
        return Connection(endpoint, if (login) connection.username.trim() else "", if (login) connection.password else "",
            if (stalker) mac else "", if (kind == SourceKind.VPORTAL) connection.portalKey else "",
            if (kind != SourceKind.VPORTAL) connection.userAgent.trim() else "",
            if (kind != SourceKind.VPORTAL) epg else "", if (stalker) connection.serial.trim() else "",
            if (stalker) connection.deviceId.trim() else "", if (stalker) connection.deviceId2.trim() else "",
            if (stalker) connection.signature.trim() else "", if (kind == SourceKind.XTREAM) connection.liveFormat else "AUTO",
            if (kind != SourceKind.VPORTAL) connection.epgShiftMinutes else 0)
    }
}
