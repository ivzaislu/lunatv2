package app.lunatv.player.ui.components

import org.junit.Assert.*
import org.junit.Test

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
        assertEquals(DrawerBackAction.OPEN_MAIN, drawerBackAction(drawer.level))
        drawer.groups()
        assertEquals(LeftLevel.GROUPS, drawer.level)
        assertEquals(DrawerBackAction.OPEN_MAIN, drawerBackAction(drawer.level))
        drawer.main()
        assertEquals(LeftLevel.MAIN, drawer.level)
        assertEquals(DrawerBackAction.EXIT_APPLICATION, drawerBackAction(drawer.level))
        drawer.groups()
        assertEquals(LeftLevel.GROUPS, drawer.level)
        drawer.close()
        assertNull(drawer.level)
    }

    @Test fun withoutSourceTreeLeftOpensMainDirectly() {
        val drawer = LeftDrawerState()
        drawer.groups()
        assertEquals(LeftLevel.MAIN, drawer.level)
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
