package app.lunatv.player.ui.vod

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import app.lunatv.core.*

/** Session-only UI state. Two catalogs, three recent category/query views each.
 * No streams, credentials or on-disk catalog copies. Large inactive feeds are dropped.
 */
internal val LocalVodBrowseMemory = staticCompositionLocalOf<VodBrowseMemory?> { null }

internal class VodViewport {
    var feed by mutableStateOf(VodFeed())
    var focused by mutableStateOf<VodKey?>(null)
    val grid = LazyGridState()
}

internal class VodBrowseSession {
    var category by mutableStateOf<String?>(null)
    var query by mutableStateOf(VodQuery())
    private val views = LinkedHashMap<Pair<String?, VodQuery>, VodViewport>(4, 0.75f, true)
    fun view(category: String?, query: VodQuery): VodViewport {
        val key = category to query
        views.entries.removeAll { it.key != key && it.value.feed.items.size > 2000 }
        val value = views.getOrPut(key) { VodViewport() }
        while (views.size > 3) views.remove(views.keys.first())
        return value
    }
    fun trim() { views.entries.removeAll { it.value.feed.items.size > 2000 } }
}

internal class VodBrowseMemory {
    private val sessions = LinkedHashMap<Pair<String, MediaKind>, VodBrowseSession>(3, 0.75f, true)
    fun session(source: String, kind: MediaKind): VodBrowseSession {
        sessions.values.forEach { it.trim() }
        val value = sessions.getOrPut(source to kind) { VodBrowseSession() }
        while (sessions.size > 2) sessions.remove(sessions.keys.first())
        return value
    }
    fun clear(source: String, kind: MediaKind) { sessions.remove(source to kind) }
}
