package app.lunatv.player.ui.sources

import app.lunatv.core.Connection
import app.lunatv.core.M3uLoadException
import app.lunatv.core.M3uLoadFailure
import app.lunatv.core.Source
import app.lunatv.core.SourceKind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SourceChecksTest {
    private val source = Source("one", "Test", SourceKind.M3U)
    private val connection = Connection("https://provider.test/list?token=secret")


    @Test fun importModeUsesItsOwnOperationAndKeepsSafeFailureCategory() = runTest {
        val controller = SourceCheckController(this, { source to connection }, { error("Check was called") })
        controller.start(source, CheckMode.IMPORT) { PlaylistCounts(3, 1, 0) }
        runCurrent()
        assertEquals(SourceCheck(CheckPhase.PARTIAL, PlaylistCounts(3, 1, 0), mode = CheckMode.IMPORT),
            controller.states.value[source.id])
        controller.start(source, CheckMode.IMPORT) { throw app.lunatv.player.data.CatalogStorageFailure() }
        runCurrent()
        assertEquals(CheckFailure.STORAGE, controller.states.value[source.id]?.failure)
        assertEquals(CheckMode.IMPORT, controller.states.value[source.id]?.mode)
    }

    @Test fun xtreamCheckVerifiesAccessWithoutPretendingToImportAPlaylist() = runTest {
        val xtream = source.copy(kind = SourceKind.XTREAM)
        var calls = 0
        var deny = false
        val controller = SourceCheckController(this, { xtream to connection }, { error("M3U operation") },
            xtreamCheck = {
                calls++
                if (deny) throw app.lunatv.core.ProviderException(app.lunatv.core.ProviderFailure.AUTHENTICATION)
            })
        controller.start(xtream); runCurrent()
        assertEquals(SourceCheck(CheckPhase.VERIFIED), controller.states.value[xtream.id])
        controller.start(xtream, CheckMode.IMPORT) { PlaylistCounts(4, 0, 0) }; runCurrent()
        assertEquals(1, calls)
        assertEquals(SourceCheck(CheckPhase.VERIFIED, PlaylistCounts(4, 0, 0), mode = CheckMode.IMPORT), controller.states.value[xtream.id])
        deny = true
        controller.start(xtream); runCurrent()
        assertEquals(CheckFailure.ACCESS, controller.states.value[xtream.id]?.failure)
    }

    @Test fun stalkerUsesSharedSessionCheckOnlyForEnabledSource() = runTest {
        val stalker = source.copy(kind = SourceKind.STALKER)
        var calls = 0
        var deny = false
        val controller = SourceCheckController(this, { error("Connection must open through shared session") },
            { error("M3U operation") }, stalkerCheck = { id ->
                assertEquals(stalker.id, id)
                calls++
                if (deny) throw app.lunatv.core.ProviderException(app.lunatv.core.ProviderFailure.AUTHENTICATION)
            })
        controller.start(stalker); runCurrent()
        assertEquals(SourceCheck(CheckPhase.VERIFIED), controller.states.value[stalker.id])
        controller.start(stalker, CheckMode.IMPORT); runCurrent()
        controller.start(stalker.copy(enabled = false)); runCurrent()
        assertEquals(1, calls)
        deny = true
        controller.start(stalker); runCurrent()
        assertEquals(CheckFailure.ACCESS, controller.states.value[stalker.id]?.failure)
    }

    @Test fun vportalChecksAccessOnlyWithoutLiveImport() = runTest {
        val portal = Source("portal", "Portal", SourceKind.VPORTAL)
        val saved = Connection("https://provider.test/", portalKey = "secret")
        var calls = 0
        var deny = false
        val controller = SourceCheckController(this, { portal to saved }, { error("Live import") },
            vportalCheck = {
                assertSame(saved, it)
                calls++
                if (deny) throw app.lunatv.core.ProviderException(app.lunatv.core.ProviderFailure.AUTHENTICATION)
            })
        controller.start(portal); runCurrent()
        assertEquals(SourceCheck(CheckPhase.VERIFIED), controller.states.value[portal.id])
        assertNull(controller.start(portal, CheckMode.IMPORT))
        assertNull(controller.start(portal.copy(enabled = false)))
        assertEquals(1, calls)
        deny = true
        controller.start(portal); runCurrent()
        assertEquals(CheckFailure.ACCESS, controller.states.value[portal.id]?.failure)
    }

    @Test fun completeAndPartialChecksKeepOnlyCounts() = runTest {
        var counts = PlaylistCounts(4, 0, 0)
        val controller = SourceCheckController(this, { source to connection }, { counts })
        controller.start(source); runCurrent()
        assertEquals(CheckPhase.VERIFIED, controller.states.value[source.id]?.phase)
        counts = PlaylistCounts(2, 1, 1)
        controller.start(source); runCurrent()
        assertEquals(SourceCheck(CheckPhase.PARTIAL, counts), controller.states.value[source.id])
        controller.invalidate(source.id)
        assertTrue(controller.states.value.isEmpty())
    }

    @Test fun cancelAndNewGenerationRejectLateCompletion() = runTest {
        val old = CompletableDeferred<PlaylistCounts>()
        var first = true
        val controller = SourceCheckController(this, { source to connection }, {
            if (first) { first = false; withContext(NonCancellable) { old.await() } }
            else PlaylistCounts(9, 0, 0)
        })
        controller.start(source); runCurrent()
        controller.cancel()
        assertTrue(controller.states.value.isEmpty())
        controller.start(source); runCurrent()
        old.complete(PlaylistCounts(1, 0, 0)); runCurrent()
        assertEquals(9, controller.states.value[source.id]?.counts?.entries)
    }

    @Test fun cancelBeforeSavedConnectionReturnsNeverDownloads() = runTest {
        val saved = CompletableDeferred<Pair<Source, Connection>>()
        var downloads = 0
        val controller = SourceCheckController(this, { withContext(NonCancellable) { saved.await() } }, {
            downloads++; PlaylistCounts(1, 0, 0)
        })
        controller.start(source); runCurrent(); controller.cancel()
        saved.complete(source to connection); runCurrent()
        assertEquals(0, downloads)
        assertTrue(controller.states.value.isEmpty())
    }

    @Test fun safeErrorsAndUnsupportedSourceNeverPretendVerified() = runTest {
        var downloads = 0
        var error: Exception = M3uLoadException(M3uLoadFailure.HTTP, 401)
        val controller = SourceCheckController(this, { source to connection }, {
            downloads++; throw error
        })
        controller.start(source.copy(kind = SourceKind.XTREAM)); runCurrent()
        assertEquals(0, downloads)
        controller.start(source); runCurrent()
        assertEquals(CheckFailure.ACCESS, controller.states.value[source.id]?.failure)
        error = IllegalStateException(connection.endpoint)
        controller.start(source); runCurrent()
        assertEquals(CheckFailure.NETWORK, controller.states.value[source.id]?.failure)
        assertFalse(controller.states.value.toString().contains("secret"))
        error = M3uLoadException(M3uLoadFailure.PARTIAL_RESPONSE, 206)
        controller.start(source); runCurrent()
        assertEquals(CheckFailure.PLAYLIST, controller.states.value[source.id]?.failure)
    }

    @Test fun missingOrUnreadableSavedConnectionIsStorageError() = runTest {
        var downloads = 0
        val controller = SourceCheckController(this, { throw IllegalStateException("private") }, {
            downloads++; PlaylistCounts(1, 0, 0)
        })
        controller.start(source); runCurrent()
        assertEquals(CheckFailure.STORAGE, controller.states.value[source.id]?.failure)
        assertEquals(0, downloads)
    }

    @Test fun coroutineCancellationInterruptsBlockedOperationAndDiscardsItsResult() = runTest {
        val started = CountDownLatch(1)
        val released = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val canceled = AtomicBoolean()
        val checker = M3uSourceChecker(this, Dispatchers.IO) {
            object : PlaylistCheckOperation {
                override fun execute(): PlaylistCounts {
                    started.countDown()
                    try {
                        check(released.await(5, TimeUnit.SECONDS))
                        return PlaylistCounts(1, 0, 0)
                    } finally { stopped.countDown() }
                }
                override fun cancel() { canceled.set(true); released.countDown() }
            }
        }
        val pending = async { checker.check(connection) }
        runCurrent()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        pending.cancel(); runCurrent()
        assertTrue(canceled.get())
        assertTrue(stopped.await(5, TimeUnit.SECONDS))
        pending.join()
        assertTrue(pending.isCancelled)
    }

    @Test fun cancellationBeforeWorkerStartsStillCancelsOperation() = runTest {
        var executed = false
        var canceled = false
        val checker = M3uSourceChecker(this, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)) {
            object : PlaylistCheckOperation {
                override fun execute(): PlaylistCounts { executed = true; return PlaylistCounts(1, 0, 0) }
                override fun cancel() { canceled = true }
            }
        }
        val pending = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { checker.check(connection) }
        pending.cancel(); runCurrent()
        assertTrue(canceled)
        assertFalse(executed)
    }
}
