package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class OsdLayoutTest {
    @Test fun corruptStoredLayoutRepairsOrderAndProtectsEssentialControls() {
        val value = OsdLayout(listOf("audio", "audio", "unknown", "transport"), setOf("audio", "stop", "settings", "transport", "unknown")).normalized()
        assertEquals(OsdLayout.DEFAULT_ORDER.toSet(), value.order.toSet())
        assertEquals(OsdLayout.DEFAULT_ORDER.size, value.order.size)
        assertEquals(setOf("audio"), value.hidden)
        assertEquals("audio", value.order.first())
    }
    @Test fun reordersOnlyAvailableActionsAndPreservesFutureActions() {
        val value = OsdLayout().move("audio", -1).toggle("guide")
        assertEquals(listOf("audio", "last", "stop", "future"), value.arrange(listOf("last", "guide", "audio", "future", "stop")) { it })
        assertEquals(value, value.toggle("stop"))
    }
}
