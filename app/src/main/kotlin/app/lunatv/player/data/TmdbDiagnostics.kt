package app.lunatv.player.data

import app.lunatv.core.TmdbEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-process counters only; no titles, credentials, URLs or response bodies. */
internal data class TmdbSourceStats(
    val lookups: Long = 0, val found: Long = 0, val noMatch: Long = 0, val noId: Long = 0,
    val http: Long = 0, val cacheHits: Long = 0, val errors: Long = 0,
    val seasonLookups: Long = 0, val seasonsFound: Long = 0,
    val artworkFallbacks: Long = 0, val fieldsApplied: Long = 0
)

internal class TmdbDiagnostics {
    private val lock = Any()
    private val values = MutableStateFlow<Map<String, TmdbSourceStats>>(emptyMap())
    val sources = values.asStateFlow()

    private fun update(sourceId: String, transform: (TmdbSourceStats) -> TmdbSourceStats) = synchronized(lock) {
        val next = LinkedHashMap(values.value)
        val old = next.remove(sourceId) ?: TmdbSourceStats()
        next[sourceId] = transform(old)
        while (next.size > 128) next.remove(next.keys.first())
        values.value = next
    }

    fun event(sourceId: String, event: TmdbEvent) = update(sourceId) { s ->
        when (event) {
            TmdbEvent.LOOKUP -> s.copy(lookups = s.lookups + 1)
            TmdbEvent.FOUND -> s.copy(found = s.found + 1)
            TmdbEvent.NO_MATCH -> s.copy(noMatch = s.noMatch + 1)
            TmdbEvent.NO_ID -> s.copy(noId = s.noId + 1)
            TmdbEvent.HTTP_REQUEST -> s.copy(http = s.http + 1)
            TmdbEvent.CACHE_HIT -> s.copy(cacheHits = s.cacheHits + 1)
            TmdbEvent.ERROR -> s.copy(errors = s.errors + 1)
            TmdbEvent.SEASON_LOOKUP -> s.copy(seasonLookups = s.seasonLookups + 1)
            TmdbEvent.SEASON_FOUND -> s.copy(seasonsFound = s.seasonsFound + 1)
        }
    }

    fun applied(sourceId: String, fields: Int, fallbacks: Int) {
        if (fields == 0 && fallbacks == 0) return
        update(sourceId) { it.copy(fieldsApplied = it.fieldsApplied + fields,
            artworkFallbacks = it.artworkFallbacks + fallbacks) }
    }

    fun reset(sourceId: String) = synchronized(lock) { values.value = values.value - sourceId }
}
