package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reuse only the last complete query for an immutable provider snapshot.
 * One result list, no cloned item metadata, no URL or credential storage. */
internal class VodQueryCache {
    private val mutex = Mutex()
    private var snapshot: List<VodItem>? = null
    private var category: String? = null
    private var query: VodQuery? = null
    private var result: List<VodItem> = emptyList()

    suspend fun rows(items: List<VodItem>, categoryId: String?, requested: VodQuery): List<VodItem> =
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (snapshot === items && category == categoryId && query == requested) return@withLock result
            val filtered = if (categoryId == null) items else items.filter { it.categoryId == categoryId }
            val computed = if (requested == VodQuery()) filtered else CatalogQueryPolicy.vod(filtered, requested)
            currentCoroutineContext().ensureActive()
            snapshot = items
            category = categoryId
            query = requested
            result = computed
            computed
        }
}
