package app.lunatv.player.ui.sources

import app.lunatv.core.Connection
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceOperationsTest {
    private val a = Source("a", "One", SourceKind.M3U)
    private val b = Source("b", "Two", SourceKind.M3U)
    private val connection = Connection("https://provider.test/list")

    @Test fun exclusiveOperationWaitsForCancelledWorkerCleanup() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val entered = CompletableDeferred<Unit>()
        val cleanup = CompletableDeferred<Unit>()
        val controller = SourceCheckController(this, { id -> (if (id == a.id) a else b) to connection },
            { error("unexpected check") })
        val coordinator = SourceOperations(this, controller, { listOf(a, b) }, { source, _ ->
            if (source.id == a.id) {
                try { entered.complete(Unit); awaitCancellation() }
                finally { withContext(NonCancellable) { cleanup.await() } }
            } else PlaylistCounts(9, 0, 0)
        }, dispatcher)
        assertTrue(coordinator.start(a))
        runCurrent()
        assertTrue(entered.isCompleted)
        assertEquals(CheckPhase.CHECKING, coordinator.states.value[a.id]?.phase)
        assertFalse(coordinator.start(b))
        assertFalse(coordinator.updateAll())
        assertFalse(coordinator.cancel(b.id))
        assertTrue(coordinator.cancel(a.id))
        runCurrent()
        assertTrue(coordinator.busy.value)
        assertFalse(coordinator.start(b))
        try {
            coordinator.mutate { fail("Mutation ran before cleanup") }
            fail("Expected busy rejection")
        } catch (_: IllegalArgumentException) {}
        cleanup.complete(Unit)
        runCurrent()
        assertFalse(coordinator.busy.value)
        assertFalse(coordinator.states.value.containsKey(a.id))
        assertTrue(coordinator.start(b))
        runCurrent()
        assertEquals(9, coordinator.states.value[b.id]?.counts?.entries)
        assertFalse(coordinator.busy.value)
    }

    @Test fun vportalUsesSharedExplicitCheckAndNeverLiveImport() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val portal = Source("portal", "Portal", SourceKind.VPORTAL)
        val saved = Connection("https://provider.test/", portalKey = "secret")
        var probes = 0
        val controller = SourceCheckController(this, { portal to saved }, { error("Live import") },
            vportalCheck = { error("Separate probe") },
            vportalSummary = { source, connection ->
                assertEquals(portal, source)
                assertSame(saved, connection)
                probes++
                false
            })
        val coordinator = SourceOperations(this, controller, { listOf(portal) },
            { _, _ -> error("Live import") }, dispatcher)
        assertFalse(coordinator.start(portal, CheckMode.IMPORT))
        assertTrue(coordinator.start(portal))
        runCurrent()
        assertEquals(1, probes)
        assertEquals(CheckPhase.VERIFIED, coordinator.states.value[portal.id]?.phase)
        assertEquals("VPORTAL_SUMMARY_INCOMPLETE", coordinator.states.value[portal.id]?.detail)
        assertFalse(coordinator.busy.value)
        assertTrue(coordinator.updateAll())
        runCurrent()
        assertEquals(1, probes)
    }

    @Test fun batchIsSequentialAndSkipsDisabledSources() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val calls = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val disabled = a.copy(id = "disabled", enabled = false)
        val rows = listOf(a, disabled, b)
        val controller = SourceCheckController(this, { id -> rows.first { it.id == id } to connection },
            { error("unexpected check") })
        val coordinator = SourceOperations(this, controller, { rows }, { source, _ ->
            calls += source.id
            if (source.id == a.id) gate.await()
            PlaylistCounts(3, 0, 0)
        }, dispatcher)
        assertTrue(coordinator.updateAll())
        runCurrent()
        assertEquals(listOf(a.id), calls)
        assertTrue(coordinator.updatingAll.value)
        assertFalse(coordinator.start(b))
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(a.id, b.id), calls)
        assertFalse(coordinator.busy.value)
        assertFalse(coordinator.updatingAll.value)
        assertEquals(CheckPhase.VERIFIED, coordinator.states.value[a.id]?.phase)
        assertEquals(CheckPhase.VERIFIED, coordinator.states.value[b.id]?.phase)
    }

    @Test fun mutationReservesCoordinatorAndNewSourceStartsOnlyAfterSave() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val controller = SourceCheckController(this, { a to connection }, { error("unexpected check") })
        val coordinator = SourceOperations(this, controller, { listOf(a) }, { source, _ ->
            calls += source.id; PlaylistCounts(1, 0, 0)
        }, dispatcher)
        val save = async { coordinator.mutate(startAfter = { it }) { gate.await(); a } }
        runCurrent()
        assertTrue(coordinator.mutating.value)
        assertFalse(coordinator.start(a))
        assertTrue(calls.isEmpty())
        gate.complete(Unit)
        runCurrent()
        assertEquals(a, save.await())
        assertEquals(listOf(a.id), calls)
        assertFalse(coordinator.busy.value)
        assertFalse(coordinator.mutating.value)
    }

    @Test fun failedSourceLookupDoesNotCrashOrLeaveCoordinatorLocked() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var broken = true
        val controller = SourceCheckController(this, { a to connection }, { error("unexpected check") })
        val coordinator = SourceOperations(this, controller, {
            if (broken) throw IllegalStateException("private storage detail")
            listOf(a)
        }, { _, _ -> PlaylistCounts(1, 0, 0) }, dispatcher)
        assertTrue(coordinator.start(a))
        runCurrent()
        assertTrue(coordinator.storageFailed.value)
        assertEquals(CheckFailure.STORAGE, coordinator.states.value[a.id]?.failure)
        assertFalse(coordinator.busy.value)
        assertFalse(coordinator.states.value.toString().contains("private"))
        broken = false
        assertTrue(coordinator.start(a))
        runCurrent()
        assertFalse(coordinator.storageFailed.value)
        assertEquals(CheckPhase.VERIFIED, coordinator.states.value[a.id]?.phase)
    }

}
