package app.lunatv.player.data.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtworkDiagnosticsTest {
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
