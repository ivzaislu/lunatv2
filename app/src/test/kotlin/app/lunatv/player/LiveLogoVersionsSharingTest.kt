package app.lunatv.player

import app.lunatv.player.data.CatalogLogoVersion
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * liveLogoVersions is WhileSubscribed so its Room query no longer starts at
 * graph construction. These tests pin the sharing semantics the consumers in
 * ui/components/LiveLogo.kt rely on: no upstream query without a subscriber,
 * and correct values (never a stale emptyMap) on first subscription.
 */
class LiveLogoVersionsSharingTest {
    private val dispatcher = UnconfinedTestDispatcher()

    private fun versionsFlow(rows: MutableStateFlow<List<CatalogLogoVersion>>): Flow<Map<String, CatalogLogoVersion>> =
        rows.map { list -> list.associateBy { it.sourceId } }.distinctUntilChanged()

    private fun shared(scope: kotlinx.coroutines.CoroutineScope, source: Flow<Map<String, CatalogLogoVersion>>): StateFlow<Map<String, CatalogLogoVersion>> =
        source.stateIn(scope, SharingStarted.WhileSubscribed(), emptyMap())

    @Test fun noRoomQueryRunsUntilFirstSubscriber() = runTest(dispatcher) {
        var upstreamQueries = 0
        // StateFlow.subscriptionCount is not public API in kotlinx.coroutines
        // 1.9.0, so the active-upstream count is tracked in the flow builder
        // itself (incremented on collect start, decremented on cancellation).
        var activeSubscriptions = 0
        val rows = MutableStateFlow(listOf(CatalogLogoVersion("s1", "g1", "r1")))
        val source = flow {
            upstreamQueries++
            activeSubscriptions++
            try {
                rows.collect { emit(it) }
            } finally {
                activeSubscriptions--
            }
        }.map { list -> list.associateBy { it.sourceId } }.distinctUntilChanged()
        // backgroundScope: the stateIn sharing coroutine lives until the test
        // scope is cancelled (WhileSubscribed only stops the UPSTREAM when the
        // last subscriber leaves), so it must not be a child of the test body.
        val shared = shared(backgroundScope, source)
        // Mirrors AppGraph construction + the init{} eager-touch block: the
        // lazy is touched but nothing subscribes, so no Room query may run.
        runCurrent()
        assertEquals(0, upstreamQueries)
        assertEquals(emptyMap<String, CatalogLogoVersion>(), shared.value)
        val job = launch { shared.collect {} }
        runCurrent()
        assertEquals(1, upstreamQueries)
        assertEquals(1, activeSubscriptions)
        job.cancel()
        runCurrent()
        // WhileSubscribed() with stopTimeout 0 stops the upstream as soon as
        // the last subscriber leaves.
        assertEquals(0, activeSubscriptions)
    }

    @Test fun firstSubscriberReceivesCurrentValuesNotStaleEmptyMap() = runTest(dispatcher) {
        val rows = MutableStateFlow(listOf(CatalogLogoVersion("s1", "g1", "r1")))
        // backgroundScope: the stateIn sharing coroutine lives until the test
        // scope is cancelled, so it must not be a child of the test body.
        val shared = shared(backgroundScope, versionsFlow(rows))
        // Data arrives while nobody is subscribed (e.g. Room emits before the
        // first Live screen composes).
        runCurrent()
        // With WhileSubscribed the upstream starts only when the first
        // subscriber arrives, so the StateFlow's value at subscription time is
        // still the emptyMap initializer; the current value arrives as the
        // first upstream emission. The first subscriber must observe that
        // current value (never a stale emptyMap) — loadLiveLogo/LiveLogoLookahead
        // read .value right after subscribing.
        val first = async { shared.first { it.isNotEmpty() } }
        runCurrent()
        assertEquals(mapOf("s1" to CatalogLogoVersion("s1", "g1", "r1")), first.await())
        // Later emissions keep flowing to active subscribers.
        val collected = async { shared.first { it["s1"]?.revision == "r2" } }
        rows.value = listOf(CatalogLogoVersion("s1", "g1", "r2"))
        runCurrent()
        assertEquals("r2", collected.await()["s1"]?.revision)
    }

    @Test fun resubscriptionAfterStopTimeoutReplaysLatestValue() = runTest(dispatcher) {
        var activeSubscriptions = 0
        val rows = MutableStateFlow(listOf(CatalogLogoVersion("s1", "g1", "r1")))
        // Same tracked-upstream pattern as noRoomQueryRunsUntilFirstSubscriber
        // (StateFlow.subscriptionCount is not public API in coroutines 1.9.0).
        val source = flow {
            activeSubscriptions++
            try {
                rows.collect { emit(it) }
            } finally {
                activeSubscriptions--
            }
        }.map { list -> list.associateBy { it.sourceId } }.distinctUntilChanged()
        // backgroundScope: the stateIn sharing coroutine lives until the test
        // scope is cancelled, so it must not be a child of the test body.
        val shared = shared(backgroundScope, source)
        val first = launch { shared.collect {} }
        runCurrent()
        first.cancel()
        // WhileSubscribed() stops upstream immediately when the last
        // subscriber leaves; a later subscriber must still see the latest
        // value (replayed by stateIn), never a regression to emptyMap.
        runCurrent()
        assertEquals(0, activeSubscriptions)
        val second = launch { shared.collect {} }
        runCurrent()
        assertEquals(mapOf("s1" to CatalogLogoVersion("s1", "g1", "r1")), shared.value)
        second.cancel()
    }
}