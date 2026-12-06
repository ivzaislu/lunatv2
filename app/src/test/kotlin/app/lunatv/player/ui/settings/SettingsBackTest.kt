package app.lunatv.player.ui.settings

import org.junit.Assert.*
import org.junit.Test

class SettingsBackTest {
    @Test fun mostRecentInnerActionConsumesBackFirst() {
        val stack = SettingsBack()
        val group = Any()
        val choice = Any()
        val events = mutableListOf<String>()
        stack.add(group) { events.add("group"); stack.remove(group) }
        stack.add(choice) { events.add("choice"); stack.remove(choice) }
        assertTrue(stack.dispatch())
        assertTrue(stack.dispatch())
        assertFalse(stack.dispatch())
        assertEquals(listOf("choice", "group"), events)
    }
}
