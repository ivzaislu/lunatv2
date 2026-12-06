package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class GuidePreferencesTest {
    @Test fun defaultsAndInvalidIntervals() {
        val defaults = GuidePreferences()
        assertTrue(defaults.automaticRefresh)
        assertTrue(defaults.showNowNext)
        assertTrue(defaults.showProgress)
        assertEquals(6L * 3600000, defaults.refreshMs)
        assertEquals(6, defaults.copy(refreshHours = -1).normalized().refreshHours)
        assertEquals(6, defaults.copy(refreshHours = 2).normalized().refreshHours)
    }

    @Test fun validIntervalsAndTogglesArePreserved() {
        for (hours in GuidePreferences.HOURS) {
            val value = GuidePreferences(false, hours, false, false).normalized()
            assertFalse(value.automaticRefresh)
            assertFalse(value.showNowNext)
            assertFalse(value.showProgress)
            assertEquals(hours * 3600000L, value.refreshMs)
        }
    }
}
