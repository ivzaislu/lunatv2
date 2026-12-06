package app.lunatv.core

/** Stable nonlocalized IDs; never persist titles, positions or media capabilities. */
data class OsdLayout(val order: List<String> = DEFAULT_ORDER, val hidden: Set<String> = emptySet()) {
    fun normalized(): OsdLayout {
        val known = DEFAULT_ORDER.toSet()
        return OsdLayout((order.filter { it in known }.distinct() + DEFAULT_ORDER).distinct(),
            hidden.filterTo(mutableSetOf()) { it in known && it !in REQUIRED })
    }
    fun toggle(id: String): OsdLayout {
        if (id !in DEFAULT_ORDER || id in REQUIRED) return normalized()
        return copy(hidden = if (id in hidden) hidden - id else hidden + id).normalized()
    }
    fun move(id: String, delta: Int): OsdLayout {
        val safe = normalized()
        val rows = safe.order.toMutableList()
        val from = rows.indexOf(id)
        if (from < 0 || delta !in listOf(-1, 1)) return safe
        val to = from + delta
        if (to !in rows.indices) return safe
        rows.add(to, rows.removeAt(from))
        return safe.copy(order = rows)
    }
    /** Render only actions provided by the actual playback session. Unknown new actions stay visible. */
    fun <T> arrange(items: List<T>, id: (T) -> String): List<T> {
        val safe = normalized()
        val rank = safe.order.withIndex().associate { it.value to it.index }
        return items.filter { id(it) !in safe.hidden }.sortedBy { rank[id(it)] ?: Int.MAX_VALUE }
    }
    companion object {
        val DEFAULT_ORDER = listOf("transport", "backward", "forward", "channels", "guide", "last", "audio",
            "subtitles", "picture", "quality", "speed", "stats", "favorite", "reconnect", "settings", "stop")
        val REQUIRED = setOf("transport", "settings", "stop")
    }
}
