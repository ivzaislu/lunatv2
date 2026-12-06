package app.lunatv.player.navigation

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    @Test fun pickerBackPreservesSection() {
        val initial = Navigation(Section.MOVIES)
        val picker = initial.addSource()
        val detail = picker.choose(SourceKind.VPORTAL)
        assertEquals(SourceKind.VPORTAL, detail.source)
        assertEquals(picker, detail.back())
        assertEquals(initial, picker.back())
    }
    @Test fun backFromSectionReturnsToTvAndRootMayExit() {
        assertEquals(Navigation(), Navigation(Section.SERIES).back())
        assertNull(Navigation().back())
    }
    @Test fun changingSectionClearsSourcePicker() {
        val changed = Navigation().addSource().choose(SourceKind.STALKER).select(Section.SETTINGS)
        assertEquals(Navigation(Section.SETTINGS), changed)
        assertEquals(Navigation(), Navigation().choose(SourceKind.XTREAM))
    }
}
