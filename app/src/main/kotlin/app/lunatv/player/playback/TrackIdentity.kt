package app.lunatv.player.playback

import java.util.Locale

/** Semantic identity, never an ordinal or Media3 group object. Conservative matching only. */
data class TrackIdentity(
    val language: String?, val label: String?, val mime: String?,
    val channels: Int?, val sampleRate: Int?, val roles: Int
) {
    companion object {
        fun from(language: String?, label: String?, mime: String?, channels: Int, sampleRate: Int, roles: Int): TrackIdentity {
            fun clean(value: String?) = value?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() && it != "und" }
            return TrackIdentity(clean(language), clean(label), clean(mime), channels.takeIf { it > 0 }, sampleRate.takeIf { it > 0 }, roles)
        }
    }
    fun uniqueChoice(kind: TrackKind, tracks: List<TrackChoice>): TrackChoice? {
        if (language == null && label == null && mime == null) return null
        return tracks.filter { it.kind == kind && it.identity == this }.singleOrNull()
    }
}
