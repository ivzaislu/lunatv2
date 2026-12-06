package app.lunatv.player.playback

import org.junit.Assert.*
import org.junit.Test

class TrackIdentityTest {
    private val id = TrackIdentity.from("RU", " Main ", "audio/ac3", 6, 48000, 0)
    private fun track(epoch: Long, index: Int, identity: TrackIdentity = id, kind: TrackKind = TrackKind.AUDIO) =
        TrackChoice(epoch, 0, index, kind, "display", "ru", false, identity)

    @Test fun reorderAndNewEpochUseSemanticIdentityNotIndex() {
        val other = id.copy(language = "de")
        assertEquals(track(10, 2), id.uniqueChoice(TrackKind.AUDIO, listOf(track(10, 0, other), track(10, 2))))
        assertEquals(id, TrackIdentity.from("ru", "main", "AUDIO/AC3", 6, 48000, 0))
    }
    @Test fun missingAmbiguousAndDifferentKindAreNotGuessed() {
        assertNull(id.uniqueChoice(TrackKind.AUDIO, emptyList()))
        assertNull(id.uniqueChoice(TrackKind.AUDIO, listOf(track(1, 0), track(1, 1))))
        assertNull(id.uniqueChoice(TrackKind.SUBTITLE, listOf(track(1, 0))))
        assertNull(id.uniqueChoice(TrackKind.AUDIO, listOf(track(1, 0, id.copy(channels = 2)))))
        val unknown = TrackIdentity.from("und", null, null, -1, -1, 0)
        assertNull(unknown.uniqueChoice(TrackKind.AUDIO, listOf(track(1, 0, unknown))))
    }
}
