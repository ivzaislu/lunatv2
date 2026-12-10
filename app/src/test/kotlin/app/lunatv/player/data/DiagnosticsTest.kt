package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
    @Test fun startupMilestonesArePositiveAndReportedOnlyOnce() {
        var now = 100L
        val messages = mutableListOf<String>()
        val trace = StartupTrace({ now }) { messages.add(it) }
        trace.channels(0); trace.epg(0)
        now = 130; trace.channels(12)
        now = 150; trace.channels(50); trace.epg(8)
        now = 160; trace.epg(10)
        assertEquals(listOf("CHANNELS_READY ELAPSED_MS=30 ROWS=12", "CACHED_EPG_READY ELAPSED_MS=50 ROWS=8"), messages)
    }

    @Test fun switchControlsNewEventsAndOnlyNumericFieldsAreAccepted() {
        val messages = mutableListOf<String>()
        val logger = DiagnosticLogger { messages.add(it) }
        logger.event(DiagnosticEvent.IMPORT_START)
        assertTrue(messages.isEmpty())
        logger.enabled = true
        logger.event(DiagnosticEvent.IMPORT_DONE, DiagnosticField.ENTRIES to 100L, DiagnosticField.ELAPSED_MS to 25L)
        logger.enabled = false
        logger.event(DiagnosticEvent.IMPORT_FAILED)
        assertEquals(listOf("IMPORT_DONE ENTRIES=100 ELAPSED_MS=25"), messages)
    }
}
