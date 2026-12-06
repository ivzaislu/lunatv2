package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class RemoteBindingsTest {
    @Test fun oldOrInvalidSettingsKeepDefaults() {
        assertEquals(RemoteBindingAction.OPTIONS, RemoteBindings.decode(RemoteButton.MENU, null))
        assertEquals(RemoteBindingAction.INFO, RemoteBindings.decode(RemoteButton.INFO, "unknown"))
        for (action in RemoteBindingAction.entries) assertEquals(action, RemoteBindings.decode(RemoteButton.INFO, action.name))
    }
    @Test fun customActionsOnlyRunOnBareVideo() {
        for (button in RemoteButton.entries) for (action in RemoteBindingAction.entries) {
            assertEquals(action, RemoteBindings.resolve(button, action, false, false))
            assertNull(RemoteBindings.resolve(button, action, true, false))
            assertNull(RemoteBindings.resolve(button, action, false, true))
            assertNull(RemoteBindings.resolve(button, action, true, true))
        }
    }
}
