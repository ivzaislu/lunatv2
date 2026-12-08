package app.lunatv.player.data

import org.junit.Assert.*
import org.junit.Test

class EpgIssueFilterTest {
    @Test fun distinguishesUnmatchedFromMatchedWithoutProgrammes() {
        val missing = EpgMatch(null, EpgMatchKind.MISSING)
        val ambiguous = EpgMatch(null, EpgMatchKind.AMBIGUOUS)
        val manual = EpgMatch("id", EpgMatchKind.MANUAL)
        val invalid = EpgMatch(null, EpgMatchKind.INVALID_MANUAL)
        val exact = EpgMatch("id", EpgMatchKind.EXACT)
        assertTrue(EpgIssueFilter.ALL.accepts(missing, false))
        assertTrue(EpgIssueFilter.MISSING.accepts(missing, false))
        assertFalse(EpgIssueFilter.MISSING.accepts(ambiguous, false))
        assertTrue(EpgIssueFilter.AMBIGUOUS.accepts(ambiguous, false))
        assertTrue(EpgIssueFilter.INVALID_MANUAL.accepts(invalid, false))
        assertTrue(EpgIssueFilter.MANUAL.accepts(invalid, false))
        assertTrue(EpgIssueFilter.MANUAL.accepts(manual, true))
        assertTrue(EpgIssueFilter.NO_PROGRAMME.accepts(exact, false))
        assertFalse(EpgIssueFilter.NO_PROGRAMME.accepts(missing, false))
        assertFalse(EpgIssueFilter.ALL.accepts(exact, true))
        assertFalse(EpgIssueFilter.ALL.accepts(manual, true))
    }
}
