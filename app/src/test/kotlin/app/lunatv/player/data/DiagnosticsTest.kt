package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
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
