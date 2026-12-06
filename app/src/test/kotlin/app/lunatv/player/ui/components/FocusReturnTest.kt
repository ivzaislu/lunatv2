package app.lunatv.player.ui.components

import androidx.compose.ui.focus.FocusRequester
import org.junit.Assert.*
import org.junit.Test

class FocusReturnTest {
    @Test fun panelKeepsOriginalFocusEvenWhenOtherNodeReportsFocus() {
        val registry = FocusReturn()
        val first = FocusRequester()
        registry.focused(first)
        registry.capture("MOVIES")
        registry.focused(FocusRequester())
        registry.capture("MOVIES")
        assertSame(first, registry.consume("MOVIES"))
        assertNull(registry.consume("MOVIES"))
    }
    @Test fun changedSectionAndDisposedNodesAreNotRestored() {
        val registry = FocusReturn()
        val first = FocusRequester()
        registry.focused(first)
        registry.capture("MOVIES")
        assertNull(registry.consume("SERIES"))
        registry.capture("MOVIES")
        registry.removed(first)
        assertNull(registry.consume("MOVIES"))
    }
}
