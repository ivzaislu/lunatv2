package app.lunatv.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Blank inputs on an edit preserve the stored value. Explicit clear flags are
 * permitted only for optional fields. Returned connections retain redacted toString. */
object LanSourceInput {
    private val optional = setOf("userAgent", "epgUrl", "serial", "deviceId", "deviceId2", "signature",
        "username", "password")
    fun fields(kind: SourceKind): Set<String> = when (kind) {
        SourceKind.M3U -> setOf("endpoint", "userAgent", "epgUrl")
        SourceKind.XTREAM -> setOf("endpoint", "username", "password", "fullLink", "userAgent", "epgUrl")
        SourceKind.STALKER -> setOf("endpoint", "mac", "username", "password", "userAgent", "epgUrl",
            "serial", "deviceId", "deviceId2", "signature")
        SourceKind.VPORTAL -> setOf("endpoint", "portalKey", "fullLink")
    }
    fun canClear(kind: SourceKind, key: String): Boolean =
        key in fields(kind) && key in optional && !(kind == SourceKind.XTREAM && key in setOf("username", "password"))

    fun parse(kind: SourceKind, form: Map<String, String>, previous: Connection? = null): Connection {
        if (kind == SourceKind.VPORTAL)
            require(form.keys.none { it in setOf("live", "shift", "format") })
        val allowed = fields(kind)
        require(form.keys.all { it in allowed || it.startsWith("clear_") && canClear(kind, it.removePrefix("clear_")) ||
            it in setOf("name", "live", "movies", "series", "shift", "format", "ack") })
        require(form.values.all { it.length <= 8192 && it.none(Char::isISOControl) })
        require(form.filterKeys { it.startsWith("clear_") }.values.all { it == "1" })
        require(form["ack"] == "1")
        fun get(key: String, old: String = ""): String {
            val v = form[key].orEmpty()
            if (form["clear_$key"] == "1") {
                require(v.isBlank())
                return ""
            }
            return v.takeUnless { it.isBlank() } ?: old
        }
        val link = form["fullLink"].orEmpty()
        val parsed = if (link.isNotBlank()) {
            when (kind) {
                SourceKind.XTREAM -> {
                    require(listOf("endpoint", "username", "password").all { form[it].isNullOrBlank() })
                    ConnectionLinks.xtream(link)
                }
                SourceKind.VPORTAL -> {
                    require(listOf("endpoint", "portalKey").all { form[it].isNullOrBlank() })
                    ConnectionLinks.vportal(link)
                }
                else -> throw IllegalArgumentException("Invalid link type")
            }
        } else null
        val old = previous
        return SourceInput.validate(kind, Connection(
            parsed?.endpoint ?: get("endpoint", old?.endpoint.orEmpty()),
            parsed?.username ?: get("username", old?.username.orEmpty()),
            parsed?.password ?: get("password", old?.password.orEmpty()),
            get("mac", old?.mac.orEmpty()), portalKey = parsed?.portalKey ?: get("portalKey", old?.portalKey.orEmpty()),
            userAgent = get("userAgent", old?.userAgent.orEmpty()),
            epgUrl = get("epgUrl", old?.epgUrl.orEmpty()), serial = get("serial", old?.serial.orEmpty()),
            deviceId = get("deviceId", old?.deviceId.orEmpty()), deviceId2 = get("deviceId2", old?.deviceId2.orEmpty()),
            signature = get("signature", old?.signature.orEmpty()),
            liveFormat = form["format"] ?: old?.liveFormat ?: "AUTO",
            epgShiftMinutes = form["shift"]?.toIntOrNull() ?: if ("shift" in form) throw IllegalArgumentException("Invalid offset")
                else old?.epgShiftMinutes ?: 0))
    }

    fun selection(source: Source, form: Map<String, String>): Source {
        require(listOf("live", "movies", "series").all { form[it] == null || form[it] == "1" })
        require(source.kind != SourceKind.VPORTAL || form["live"] == null)
        return SourceInput.selection(source, form["live"] == "1", form["movies"] == "1", form["series"] == "1")
    }
    fun name(value: String?, connection: Connection): String =
        SourceInput.name(value.orEmpty().ifBlank { connection.endpoint.toHttpUrlOrNull()?.host.orEmpty() })
}
