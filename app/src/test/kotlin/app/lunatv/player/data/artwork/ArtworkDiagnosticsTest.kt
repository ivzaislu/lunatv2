package app.lunatv.player.data.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtworkDiagnosticsTest {
    @Test fun artworkWorkCountersSeparateLiveAndVod() {
        val work = ArtworkWorkCounters()
        work.add(true, ArtworkWork.RAM_RETURN, 3)
        work.add(false, ArtworkWork.HTTP_START)
        work.add(false, ArtworkWork.DECODE_ATTEMPT, 2)
        work.add(false, ArtworkWork.DECODE_SUCCESS)
        work.add(false, ArtworkWork.DECODE_MS, 17)
        assertEquals(ArtworkWorkSnapshot(ramReturns = 3), work.snapshot(true))
        assertEquals(ArtworkWorkSnapshot(httpStarts = 1, decodeAttempts = 2,
            decodeSuccesses = 1, decodeMs = 17), work.snapshot(false))
    }

    @Test fun eventsAreSeparatedByOriginAndResetTogether() {
        val diagnostics = ArtworkDiagnostics()
        diagnostics.event(null, LogoEvent.LOADED)
        diagnostics.event(LogoSource.PLAYLIST, LogoEvent.LOADED)
        diagnostics.event(LogoSource.PLAYLIST, LogoEvent.LOADED)
        diagnostics.event(LogoSource.EPG, LogoEvent.HTTP)
        diagnostics.event(LogoSource.EPG, LogoEvent.NO_URL)
        assertEquals(2L, diagnostics.snapshot(LogoSource.PLAYLIST).getValue(LogoEvent.LOADED))
        assertEquals(0L, diagnostics.snapshot(LogoSource.EPG).getValue(LogoEvent.LOADED))
        assertEquals(1L, diagnostics.snapshot(LogoSource.EPG).getValue(LogoEvent.HTTP))
        assertEquals(1L, diagnostics.snapshot(LogoSource.EPG).getValue(LogoEvent.NO_URL))
        diagnostics.reset()
        assertTrue(LogoSource.entries.all { source -> diagnostics.snapshot(source).values.all { it == 0L } })
    }
}
