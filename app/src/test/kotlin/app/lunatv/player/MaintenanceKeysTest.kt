package app.lunatv.player

import app.lunatv.player.data.bindingWarmSources
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class MaintenanceKeysTest {
    @Test fun bindingWarmIdentityIgnoresRenamesAndOrderButKeepsGenerationAndSize() {
        val a = app.lunatv.player.data.CatalogSource("a", "First", "g1", 10)
        val b = app.lunatv.player.data.CatalogSource("b", "Second", "g2", 20)
        val original = listOf(a, b).bindingWarmSources()
        assertEquals(original, listOf(b, a.copy(name = "Renamed")).bindingWarmSources())
        org.junit.Assert.assertNotEquals(original, listOf(a.copy(generation = "g3"), b).bindingWarmSources())
        org.junit.Assert.assertNotEquals(original, listOf(a.copy(entries = 11), b).bindingWarmSources())
    }

    private data class Row(val id: String, val generation: String, val name: String)

    @Test fun sourceMaintenanceIgnoresPresentationAndOrder() = runBlocking {
        val a = Row("a", "1", "First")
        val b = Row("b", "1", "Second")
        val rows = flowOf(listOf(a, b), listOf(b, a.copy(name = "Renamed")),
            listOf(a.copy(generation = "2"), b), listOf(b), emptyList())
        assertEquals(listOf(setOf("a", "b"), setOf("b"), emptySet<String>()),
            rows.maintenanceKeys { it.id }.toList())
        assertEquals(listOf(setOf("a" to "1", "b" to "1"),
            setOf("a" to "2", "b" to "1"), setOf("b" to "1"), emptySet<Pair<String, String>>()),
            rows.maintenanceKeys { it.id to it.generation }.toList())
    }
}
