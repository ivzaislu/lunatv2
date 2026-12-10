package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
    @Test fun epgTraceLogsBeforeWorkAndThrottlesEachPhaseIndependently() {
        var now = 0L
        val messages = mutableListOf<String>()
        val logger = DiagnosticLogger { messages.add(it) }.apply { enabled = true }
        val trace = EpgWorkTrace(EpgWorkKind.WARM, 25, logger) { now }
        trace.step(EpgWorkPhase.WAIT_MUTEX, 0)
        trace.step(EpgWorkPhase.SQL, 0)
        trace.step(EpgWorkPhase.SQL, 5)
        now = 999_000_000L
        trace.step(EpgWorkPhase.SQL, 10)
        now = 1_000_000_000L
        trace.step(EpgWorkPhase.SQL, 15)
        trace.finish(EpgWorkOutcome.BUDGET, 20)
        assertEquals(5, messages.size)
        assertTrue(messages[0].startsWith("EPG_WARM_START OPERATION="))
        assertTrue(messages[1].contains("PHASE=2 SCANNED=0"))
        assertTrue(messages[2].contains("PHASE=3 SCANNED=0"))
        assertTrue(messages[3].contains("PHASE=3 SCANNED=15"))
        assertTrue(messages[4].contains("OUTCOME=2 SCANNED=20 CHANNELS=25 ELAPSED_MS=1000"))
        assertEquals(1, messages.map { it.substringAfter("OPERATION=").substringBefore(' ') }.distinct().size)
    }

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
