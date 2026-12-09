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

    @Test fun nestedChoicePagesRestoreOnlyTheirOwnOriginInReverseOrder() {
        val pages = SettingsPages()
        val restored = mutableListOf<String>()
        val remote = SettingsPages.Page("Remote", { restored.add("remote") }) {}
        val gesture = SettingsPages.Page("Gesture", { restored.add("gesture") }) {}
        pages.push(remote)
        pages.push(gesture)
        assertFalse(pages.popIfCurrent(remote))
        assertEquals(listOf(remote, gesture), pages.stack)
        assertTrue(pages.popIfCurrent(gesture))
        assertEquals(listOf(remote), pages.stack)
        assertTrue(pages.pop())
        assertFalse(pages.pop())
        assertEquals(listOf("gesture", "remote"), restored)
    }

    @Test fun closingSettingsDiscardsPagesWithoutRestoringHiddenRows() {
        val pages = SettingsPages()
        var restores = 0
        pages.push(SettingsPages.Page("Choice", { restores++ }) {})
        pages.clear()
        assertTrue(pages.stack.isEmpty())
        assertFalse(pages.pop())
        assertEquals(0, restores)
    }

}
