package app.lunatv.player.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** A canceled UI/Activity waiter must not cancel an in-flight process-owned import.
 * A second request for the same configuration joins that import rather than forcing another.
 */
internal class EpgImportCoordinator<T>(private val scope: CoroutineScope) {
    private val lock = Any()
    private val active = mutableMapOf<String, Deferred<T>>()

    suspend fun run(key: String, action: suspend () -> T): T {
        val task = synchronized(lock) {
            active[key]?.takeUnless { it.isCompleted } ?: scope.async(start = CoroutineStart.LAZY) {
                action()
            }.also { job ->
                active[key] = job
                job.invokeOnCompletion {
                    synchronized(lock) { if (active[key] === job) active.remove(key) }
                }
            }
        }
        task.start()
        return task.await()
    }
}
