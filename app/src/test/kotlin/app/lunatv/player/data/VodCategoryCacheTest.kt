package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class VodCategoryCacheTest {
    private val source = MovieSource("s", "Source", "rev", SourceKind.STALKER.name)
    private val kind = MediaKind.MOVIE
    private val old = VodCategorySummary(listOf(VodCategory("1", "Drama")), mapOf("vod" to 123L))
    private val updated = VodCategorySummary(listOf(VodCategory("1", "Drama"), VodCategory("2", "Comedy")),
        mapOf("vod" to null, "series" to 5L))

    @Test fun savedCategoriesAppearBeforeRefreshAndFailedRefreshDoesNotReplaceThem() = runBlocking {
        val store = VodCategoryStore(RuntimeEnvironment.getApplication(), null)
        try {
            var now = 100L * VodCategoryStore.DAY
            store.access(source, kind, now)
            assertTrue(store.write(source, kind, old, now))
            var calls = 0
            var fail = false
            val cache = VodCategoryCache(store, now = { now }, load = { _, _ ->
                calls++
                if (fail) throw ProviderException(ProviderFailure.NETWORK)
                updated
            })
            assertEquals(old, cache.observe(listOf(source), kind).toList().single().summaries[source.id])
            assertEquals(0, calls)
            now += VodCategoryStore.DAY
            val states = cache.observe(listOf(source), kind).toList()
            assertEquals(old, states.first().summaries[source.id])
            assertEquals(updated, states.last().summaries[source.id])
            assertEquals(updated, store.read(source, kind)?.summary)
            assertEquals(1, calls)
            now += VodCategoryStore.DAY
            fail = true
            val failed = cache.observe(listOf(source), kind).toList()
            assertEquals(updated, failed.last().summaries[source.id])
            assertTrue(failed.last().failed)
            assertEquals(updated, store.read(source, kind)?.summary)
            assertEquals(2, calls)
            now += VodCategoryStore.RETRY - 1
            cache.observe(listOf(source), kind).toList()
            assertEquals(2, calls)
            now += 1
            cache.observe(listOf(source), kind).toList()
            assertEquals(3, calls)
        } finally { store.close() }
    }

    @Test fun obsoleteVPortalCategoriesRefreshWithoutWaitingForDailyTtl() = runBlocking {
        val store = VodCategoryStore(RuntimeEnvironment.getApplication(), null)
        try {
            val portal = source.copy(kind = SourceKind.VPORTAL.name)
            val old = VodCategorySummary(listOf(VodCategory("old", "Old")))
            val fixed = VodCategorySummary(listOf(VodCategory("movie", "Films")),
                mapOf(VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION))
            store.access(portal, MediaKind.MOVIE, 1000)
            store.attempted(portal, MediaKind.MOVIE, 1000)
            assertTrue(store.write(portal, MediaKind.MOVIE, old, 1000))
            assertNull(store.read(portal, MediaKind.MOVIE)?.summary)
            val cache = VodCategoryCache(store, now = { 1100L }, load = { _, _ -> fixed })
            val states = mutableListOf<VodCategoryCache.State>()
            cache.observe(listOf(portal), MediaKind.MOVIE).collect { states.add(it) }
            assertTrue(states.first().summaries.isEmpty())
            assertEquals(fixed, states.last().summaries[portal.id])
            assertEquals(fixed, store.read(portal, MediaKind.MOVIE)?.summary)
        } finally { store.close() }
    }

    @Test fun vportalSummaryUsesExistingStoreAndKeepsBothOnFailedProbe() = runBlocking {
        val store = VodCategoryStore(RuntimeEnvironment.getApplication(), null)
        try {
            val portal = source.copy(kind = SourceKind.VPORTAL.name)
            val kinds = setOf(MediaKind.MOVIE, MediaKind.SERIES)
            val category = VodCategory("category", "Films and series", reportedCount = 300)
            val both = VPortalCategorySummaries(VodCategorySummary(listOf(category), mapOf("vod" to null, "vportal_memberships" to 300,
                VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION)),
                VodCategorySummary(listOf(category), mapOf("series" to null, "vportal_memberships" to 300,
                    VPORTAL_CATEGORY_CLASSIFICATION_KEY to VPORTAL_CATEGORY_CLASSIFICATION_VERSION)))
            val cache = VodCategoryCache(store, load = { _, _ -> error("Ordinary browse loader") })
            var calls = 0
            assertTrue(cache.refreshVPortal(portal, kinds) { calls++; both })
            assertEquals(1, calls)
            assertEquals(both.movies, store.read(portal, MediaKind.MOVIE)?.summary)
            assertEquals(both.series, store.read(portal, MediaKind.SERIES)?.summary)
            assertFalse(cache.refreshVPortal(portal, kinds) { null })
            assertEquals(both.movies, cache.peek(listOf(portal))[portal.id]?.first)
            assertEquals(both.series, cache.peek(listOf(portal))[portal.id]?.second)
        } finally { store.close() }
    }

    @Test fun cleanupUsesAccessNotRefreshAndRevisionCannotResurrectOldRow() {
        val store = VodCategoryStore(RuntimeEnvironment.getApplication(), null)
        try {
            val t = 100L * VodCategoryStore.DAY
            val recent = source.copy(id = "recent")
            store.access(source, kind, t)
            store.access(recent, kind, t + VodCategoryStore.DAY)
            store.write(source, kind, old, t + 29 * VodCategoryStore.DAY)
            store.write(recent, kind, old, t + 29 * VodCategoryStore.DAY)
            assertEquals(1, store.pruneIfDue(t + 30 * VodCategoryStore.DAY))
            assertNull(store.read(source, kind))
            assertEquals(old, store.read(recent, kind)?.summary)
            assertEquals(0, store.pruneIfDue(t + 30 * VodCategoryStore.DAY + 1))
            val changed = recent.copy(revision = "new")
            store.access(changed, kind, t + 30 * VodCategoryStore.DAY)
            assertFalse(store.write(recent, kind, old, t + 30 * VodCategoryStore.DAY))
            assertNull(store.read(changed, kind)?.summary)
            store.pruneSources(emptySet())
            assertNull(store.read(changed, kind))
        } finally { store.close() }
    }
}
