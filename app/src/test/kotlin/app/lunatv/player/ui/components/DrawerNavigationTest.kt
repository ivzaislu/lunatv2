package app.lunatv.player.ui.components

import org.junit.Assert.*
import org.junit.Test
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import app.lunatv.player.ui.theme.LunaColors
import app.lunatv.player.navigation.Section

class DrawerNavigationTest {
    private fun model(source: String?) = DrawerCategories("Groups",
        listOf(DrawerCategory(null, "All"), DrawerCategory("g", "Group")),
        "g", {}, sources = listOf(DrawerCategory(null, "All playlists"),
            DrawerCategory("a", "A"), DrawerCategory("b", "B")), selectedSource = source)

    @Test fun onlySelectedSourceHasNestedCategoriesAndKeysAreDistinct() {
        val rows = drawerTreeRows(model("b"))
        assertEquals(listOf("source:all", "source:id:a", "source:id:b", "group:all", "group:id:g"), rows.map { it.key })
        assertEquals(listOf("source:all", "group:all", "group:id:g", "source:id:a", "source:id:b"),
            drawerTreeRows(model(null)).map { it.key })
    }

    @Test fun sameDrawerRetainsMainWhenCategoryProviderDisappears() {
        val drawer = LeftDrawerState()
        val provider: () -> DrawerCategories? = { model("a") }
        drawer.register(provider)
        drawer.groups()
        assertEquals(LeftLevel.GROUPS, drawer.level)
        drawer.unregister(provider)
        assertEquals(LeftLevel.MAIN, drawer.level)
        drawer.close()
        assertNull(drawer.level)
    }

    @Test fun leftNavigationEntersGroupsBeforeMainAndOnlyMainBackExits() {
        val drawer = LeftDrawerState()
        drawer.register { model("a") }
        assertEquals(DrawerBackAction.OPEN_GROUPS, drawerBackAction(drawer.level, true))
        drawer.back { fail("unexpected exit") }
        assertEquals(LeftLevel.GROUPS, drawer.level)
        assertEquals(DrawerBackAction.OPEN_MAIN, drawerBackAction(drawer.level, true))
        drawer.back { fail("unexpected exit") }
        assertEquals(LeftLevel.MAIN, drawer.level)
        assertEquals(DrawerBackAction.EXIT_APPLICATION, drawerBackAction(drawer.level, true))
        var exits = 0
        drawer.back { exits++ }
        assertEquals(1, exits)
        drawer.groups()
        assertEquals(LeftLevel.GROUPS, drawer.level)
        drawer.close()
        assertNull(drawer.level)
    }

    @Test fun fullMenuBackCallsExitEvenAfterSourceProviderChanges() {
        val drawer = LeftDrawerState()
        val provider: () -> DrawerCategories? = { model("a") }
        drawer.register(provider)
        drawer.groups()
        drawer.back { fail("playlist Back must expand main") }
        drawer.unregister(provider)
        assertEquals(LeftLevel.MAIN, drawer.level)
        var exits = 0
        drawer.back { exits++ }
        assertEquals(1, exits)
        // The exit path must not collapse the drawer and re-enter root Back.
        assertEquals(LeftLevel.MAIN, drawer.level)
    }

    @Test fun withoutSourceTreeLeftOpensMainDirectly() {
        val drawer = LeftDrawerState()
        drawer.groups()
        assertEquals(LeftLevel.MAIN, drawer.level)
    }

    @Test fun collapsedSelectedPlaylistKeepsHeadersAndDoesNotMutateSource() {
        val current = model("b")
        assertEquals(listOf("source:all", "source:id:a", "source:id:b"),
            drawerTreeRows(current, expanded = false).map { it.key })
        assertEquals("b", current.selectedSource)
        assertEquals(5, drawerTreeRows(current, expanded = true).size)
        assertEquals(3, drawerTreeRows(model(null), expanded = false).size)
    }

    @Test fun contentShiftMatchesSharedMenuWidth() {
        val available = 1000.dp
        val compact = drawerWidths(null, true, available)
        val groups = drawerWidths(LeftLevel.GROUPS, true, available)
        val main = drawerWidths(LeftLevel.MAIN, true, available)
        assertEquals(0.dp, drawerContentShift(compact, compact.rail))
        assertEquals(300.dp, drawerContentShift(groups, compact.rail))
        assertEquals(main.total - compact.rail, drawerContentShift(main, compact.rail))
        assertTrue(main.total > groups.total)
        assertEquals(DrawerBackAction.OPEN_MAIN, drawerBackAction(null, false))
    }

    @Test fun compactRailNeverShowsSectionSelection() {
        for (current in Section.entries) {
            for (item in Section.entries) {
                assertFalse(railSectionSelected(null, current, item))
                assertFalse(railSectionSelected(LeftLevel.GROUPS, current, item))
                assertEquals(current == item, railSectionSelected(LeftLevel.MAIN, current, item))
            }
        }
    }

    @Test fun railIsLighterWithoutChangingPlaylistOrContentPalette() {
        assertEquals(Color(0xFF273442), LunaColors.NavigationRail)
        assertEquals(Color(0xFF1D2631), LunaColors.Navigation)
        assertEquals(Color(0xFF151B23), LunaColors.Background)
        assertEquals(Color(0xFF273442), LunaColors.Surface)
        assertEquals(Color(0xFF344D65), LunaColors.Focus)
    }

    @Test fun browseContentStartsAtNavigationEdgeInAllStates() {
        val available = 1000.dp
        for (level in listOf(null, LeftLevel.GROUPS, LeftLevel.MAIN)) {
            val widths = drawerWidths(level, true, available)
            val reserved = drawerWidths(null, true, available).rail
            assertEquals(widths.total, reserved + drawerContentShift(widths, reserved))
        }
    }

    @Test fun staleNestedScreenCannotRestoreAnotherScreensRail() {
        val drawer = LeftDrawerState()
        val a = Any()
        val b = Any()
        drawer.hideCompact(a)
        drawer.hideCompact(b)
        drawer.restoreCompact(a)
        assertFalse(drawer.compactVisible)
        drawer.restoreCompact(b)
        assertTrue(drawer.compactVisible)
    }
}
