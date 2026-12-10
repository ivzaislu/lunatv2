package app.lunatv.player.ui.catalog

import app.lunatv.core.*
import app.lunatv.player.data.CatalogSource
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogBrowserTest {
    private fun source(id: String = "one", generation: String = "gen", count: Int = 101) =
        CatalogSource(id, id, generation, count)
    private fun index(source: CatalogSource) = PlaylistIndex.build(source.sourceId, source.generation,
        (0 until source.entries).map { PlaylistSeed(it, "Channel $it", if (it % 2 == 0) "Even" else null,
            null, "tvg-$it", "key-$it") })

    @Test fun startupRestoresNonDefaultSourceAndChannelBeforeSourceDiscovery() = runTest {
        val first = source("first")
        val second = source("second")
        val id = index(second).page(null, 1).first().ref.stableId
        val browser = CatalogBrowser(this) { index(it) }
        browser.restore(second.sourceId, id)
        browser.activate()
        browser.sources(listOf(first, second))
        advanceUntilIdle()
        assertEquals(second.sourceId, browser.state.value.sourceId)
        assertEquals(id, browser.state.value.focusedId)
        assertEquals(1, browser.state.value.page)
    }

    @Test fun initialSourcesAndPoliciesTriggerOneLoadAndLaterPolicyChangeReloads() = runTest {
        var loads = 0
        val browser = CatalogBrowser(this) { loads++; delay(100); index(it) }
        assertFalse(browser.state.value.sourcesLoaded)
        browser.activate()
        val available = listOf(source())
        browser.sources(available, reloadPolicies = true)
        runCurrent()
        assertTrue(browser.state.value.sourcesLoaded)
        advanceUntilIdle()
        assertEquals(1, loads)
        assertEquals(101, browser.state.value.resultCount)
        browser.sources(available, reloadPolicies = true)
        advanceUntilIdle()
        assertEquals(2, loads)
        browser.sources(available)
        advanceUntilIdle()
        assertEquals(2, loads)
    }

    @Test fun hidingChannelReloadsSameGenerationAndRestoresWithoutChangingOthers() = runTest {
        val available = source(count = 5)
        val base = index(available)
        val hidden = base.snapshotRows()[1].ref
        var policy = PlaylistGroupPolicy()
        val browser = CatalogBrowser(this) { base.withGroups(policy) }
        browser.sources(listOf(available))
        browser.activate()
        advanceUntilIdle()
        assertEquals(5, browser.state.value.resultCount)
        policy = policy.setChannelVisible(hidden.stableId, false)
        browser.sources(listOf(available), reloadPolicies = true)
        advanceUntilIdle()
        assertEquals(4, browser.state.value.resultCount)
        assertFalse(browser.state.value.allRows.any { it.ref.stableId == hidden.stableId })
        assertEquals(-1, browser.positionOf(hidden))
        browser.deactivate()
        policy = policy.setChannelVisible(hidden.stableId, true)
        browser.sources(listOf(available), reloadPolicies = true)
        browser.activate()
        advanceUntilIdle()
        assertEquals(5, browser.state.value.resultCount)
        assertTrue(browser.positionOf(hidden) >= 0)
    }

    @Test fun emptySourcesAreDistinguishedFromStartup() = runTest {
        val browser = CatalogBrowser(this) { index(it) }
        assertFalse(browser.state.value.sourcesLoaded)
        browser.sources(emptyList())
        assertTrue(browser.state.value.sourcesLoaded)
        assertTrue(browser.state.value.sources.isEmpty())
    }

    @Test fun sourceGroupPageAndFocusAreRestoredAcrossPlayerExit() = runTest {
        val browser = CatalogBrowser(this) { index(it) }
        browser.sources(listOf(source()))
        assertFalse(browser.state.value.loading)
        browser.activate(); runCurrent()
        browser.page(1)
        val row = browser.state.value.rows[20]
        browser.focus(row.ref.stableId)
        browser.deactivate(); browser.activate(); runCurrent()
        assertEquals(1, browser.state.value.page)
        assertEquals(row.ref.stableId, browser.state.value.focusedId)
        browser.group(browser.state.value.groups.first().id)
        assertEquals(0, browser.state.value.page)
        assertEquals(2, browser.state.value.pages)
        assertTrue(browser.state.value.rows.all { it.ref.ordinal % 2 == 0 })
    }

    @Test fun fullscreenSelectionOutsideGroupRestoresCatalogAndRejectsStaleGeneration() = runTest {
        val browser = CatalogBrowser(this) { index(it) }
        browser.sources(listOf(source())); browser.activate(); runCurrent()
        val all = browser.sourceRows("one", "gen")!!
        val even = all.first { it.ref.ordinal == 0 }
        val odd = all.first { it.ref.ordinal == 99 }
        browser.group(even.groupId)
        assertFalse(browser.state.value.allRows.any { it.ref.stableId == odd.ref.stableId })
        browser.deactivate()
        browser.playbackFocus("one", "gen", odd.ref.stableId)
        browser.activate(); runCurrent()
        assertEquals(odd.groupId, browser.state.value.groupId)
        assertEquals(odd.ref.stableId, browser.state.value.focusedId)
        browser.playbackFocus("one", "old", even.ref.stableId)
        assertEquals(odd.ref.stableId, browser.state.value.focusedId)
        assertNull(browser.sourceRows("one", "old"))
    }

    @Test fun continuousRowsCrossInternalPageAndKeepFocus() = runTest {
        val browser = CatalogBrowser(this) { index(it) }
        browser.sources(listOf(source())); browser.activate(); runCurrent()
        assertEquals(101, browser.state.value.allRows.size)
        val last = browser.state.value.allRows.last()
        browser.focus(last.ref.stableId)
        assertEquals(2, browser.state.value.page)
        assertEquals(last.ref.stableId, browser.state.value.focusedId)
        assertEquals(101, browser.state.value.allRows.size)
    }

    @Test fun lateLoadCannotReplaceNewSourceAndDisabledSelectionFallsBack() = runTest {
        val old = CompletableDeferred<PlaylistIndex>()
        val first = source()
        val second = source("two")
        val browser = CatalogBrowser(this) {
            if (it.sourceId == "one") withContext(NonCancellable) { old.await() } else index(it)
        }
        browser.sources(listOf(first, second)); browser.activate(); runCurrent()
        browser.source("two"); runCurrent()
        old.complete(index(first)); runCurrent()
        assertEquals("two", browser.state.value.sourceId)
        assertTrue(browser.state.value.rows.all { it.ref.sourceId == "two" })
        browser.sources(emptyList()); runCurrent()
        assertTrue(browser.state.value.rows.isEmpty())
        assertNull(browser.state.value.sourceId)
    }

    @Test fun allPlaylistsMergeGroupsAndKeepSourceScopedPlaybackFocus() = runTest {
        val browser = CatalogBrowser(this, StandardTestDispatcher(testScheduler)) { index(it) }
        val one = source("one", "g1", 3)
        val two = source("two", "g2", 5)
        browser.sources(listOf(one, two)); browser.activate(); runCurrent()
        assertEquals("one", browser.state.value.sourceId)
        browser.source(null); runCurrent()
        assertNull(browser.state.value.sourceId)
        assertEquals(8, browser.state.value.allRows.size)
        assertEquals(listOf(5, 3), browser.state.value.groups.map { it.count })
        val second = browser.state.value.allRows.last()
        assertEquals("two", second.ref.sourceId)
        browser.playbackFocus("two", "g2", second.ref.stableId)
        assertEquals(second.ref.stableId, browser.state.value.focusedId)
        browser.playbackFocus("two", "old", second.ref.stableId)
        assertNull(browser.sourceRows("two", "old"))
        browser.deactivate(); browser.activate(); runCurrent()
        assertEquals(second.ref.stableId, browser.state.value.focusedId)
        browser.group(browser.state.value.groups.first().id)
        assertEquals(5, browser.state.value.allRows.size)
        browser.source("two"); runCurrent()
        assertEquals("two", browser.state.value.sourceId)
        assertEquals(5, browser.state.value.allRows.size)
        assertTrue(browser.state.value.allRows.all { it.ref.sourceId == "two" })
        browser.source(null); runCurrent()
        browser.sources(listOf(one)); runCurrent()
        assertNull(browser.state.value.sourceId)
        assertEquals(3, browser.state.value.allRows.size)
        browser.deactivate()
    }

    @Test fun newGenerationRestoresStableFocusWhileReplacingOpaqueReference() = runTest {
        val browser = CatalogBrowser(this) { index(it) }
        browser.sources(listOf(source())); browser.activate(); runCurrent()
        browser.page(2)
        val old = browser.state.value.rows.single()
        browser.focus(old.ref.stableId)
        browser.sources(listOf(source(generation = "new"))); runCurrent()
        assertEquals(2, browser.state.value.page)
        val next = browser.state.value.rows.single()
        assertEquals(old.ref.stableId, next.ref.stableId)
        assertEquals("new", next.ref.generation)
    }


    @Test fun closingDuringLoadDiscardsEvenNonCooperativeCompletion() = runTest {
        val pending = CompletableDeferred<PlaylistIndex>()
        val source = source()
        val browser = CatalogBrowser(this) { withContext(NonCancellable) { pending.await() } }
        browser.sources(listOf(source)); browser.activate(); runCurrent()
        browser.deactivate()
        pending.complete(index(source)); runCurrent()
        assertTrue(browser.state.value.rows.isEmpty())
        assertFalse(browser.state.value.loading)
    }

    @Test fun searchAcrossPagesAndClearRestoreOriginalRows() = runTest {
        val browser = CatalogBrowser(this, StandardTestDispatcher(testScheduler)) { index(it) }
        browser.sources(listOf(source())); browser.activate(); runCurrent()
        browser.query(CatalogQuery("Channel 100")); runCurrent()
        assertEquals(1, browser.state.value.resultCount)
        assertEquals(100, browser.state.value.rows.single().ref.ordinal)
        browser.query(CatalogQuery("not found")); runCurrent()
        assertTrue(browser.state.value.rows.isEmpty())
        assertEquals(0, browser.state.value.pages)
        browser.query(CatalogQuery()); runCurrent()
        assertEquals(101, browser.state.value.resultCount)
        assertEquals(50, browser.state.value.rows.size)
    }

    @Test fun failuresAndLeavingDuringLoadNeverExposeLateRows() = runTest {
        var fail = true
        val browser = CatalogBrowser(this) { if (fail) error("private URL") else index(it) }
        browser.sources(listOf(source())); browser.activate(); runCurrent()
        assertTrue(browser.state.value.failed)
        assertTrue(browser.state.value.rows.isEmpty())
        fail = false; browser.refresh(); runCurrent()
        assertFalse(browser.state.value.failed)
        assertEquals(50, browser.state.value.rows.size)
        browser.page(999)
        assertEquals(0, browser.state.value.page)
        browser.deactivate()
    }
}
