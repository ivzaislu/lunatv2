package app.lunatv.player.data

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class EpgImportCoordinatorTest {
    @Test fun cancelingWaiterDoesNotRestartImportAndManualRequestJoins() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = EpgImportCoordinator<Int>(scope)
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val runs = java.util.concurrent.atomic.AtomicInteger()
            val first = launch {
                coordinator.run("global") {
                    runs.incrementAndGet()
                    started.complete(Unit)
                    finish.await()
                    42
                }
            }
            withTimeout(5000) { started.await() }
            first.cancelAndJoin()
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.run("global") { runs.incrementAndGet(); -1 }
            }
            finish.complete(Unit)
            assertEquals(42, withTimeout(5000) { second.await() })
            assertEquals(1, runs.get())
            assertEquals(43, coordinator.run("global") { runs.incrementAndGet(); 43 })
            assertEquals(2, runs.get())
        } finally { scope.cancel() }
    }
}
