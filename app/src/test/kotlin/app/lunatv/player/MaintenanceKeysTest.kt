package app.lunatv.player

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class MaintenanceKeysTest {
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
