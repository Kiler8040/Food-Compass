package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.data.source.parseServerStore
import nl.fontys.foodcompass.ui.components.demoBackdropFor
import org.junit.Assert.*
import org.junit.Test

class DemoMapBackdropTest {
    @Test
    fun `shelves and bands follow server anchors without modifying routes`() {
        val original = TestData.store
        val coordinates = listOf(
            6.3f to 9.8f, 4.8f to 9.8f, 3.3f to 9.8f, 1.8f to 9.8f,
            1.8f to 7.8f, 3.3f to 7.8f, 4.8f to 7.8f, 6.3f to 7.8f,
            6.3f to 5.8f, 4.8f to 5.8f, 3.3f to 5.8f, 1.8f to 5.8f,
            1.8f to 3.8f, 3.3f to 3.8f, 4.8f to 3.8f, 6.3f to 3.8f,
        )
        val points = coordinates.mapIndexed { i, (x, y) ->
            MapPoint(i + 8, PointType.SHELF, "Pickup", x, y, null)
        } + listOf(
            MapPoint(24, PointType.ENTRANCE, "Entrance", 4.5f, 11.7f, null),
            MapPoint(25, PointType.CHECKOUT, "Exit", 4.5f, 0.3f, null),
        )
        val zones = listOf(10.8f, 8.8f, 6.8f, 4.8f, 2.8f).mapIndexed { i, y ->
            Zone((11 + i).toString(), "Zone B${i + 1}", 0xFF64748BL, 4.5f, y, 0f, 0f)
        }
        val store = original.copy(name = "Demo Store", entrancePointId = 24, checkoutPointId = 25,
            points = points, zones = zones, shelfUnits = emptyList(), walls = emptyList(), connections = emptyList())
        val backdrop = requireNotNull(demoBackdropFor(store))
        assertEquals(16, backdrop.shelves.size)
        assertEquals(listOf("15", "14", "13", "12", "11"), backdrop.bands.map { it.id })
        assertEquals(listOf(0f, 3.8f, 5.8f, 7.8f, 9.8f), backdrop.bands.map { it.y }.map { kotlin.math.round(it * 10) / 10 })
        assertTrue(backdrop.shelves.all { it.x + it.width <= 4.001f || it.x >= 4.999f })
        backdrop.shelves.forEach { shelf ->
            val point = store.pointsById.getValue(requireNotNull(shelf.label).toInt())
            assertEquals(point.y + 0.2f, shelf.y, 0.001f)
            assertTrue(shelf.width > 0)
        }
        assertTrue(store.shelfUnits.isEmpty())
        assertTrue(store.connections.isEmpty())
        assertTrue(store.zones.all { it.width == 0f })
        assertNull(demoBackdropFor(store.copy(name = "Another store")))
        assertNull(demoBackdropFor(original))
    }

    @Test
    fun `the live server store gets the drawn layout with five rows`() {
        val live = parseServerStore(java.io.File("src/test/resources/server/store_1_data_2026-12-04.json").readText(), 1)
        val backdrop = requireNotNull(demoBackdropFor(live))
        assertEquals(20, backdrop.shelves.size)
        assertEquals(5, backdrop.bands.size)
        assertEquals(6, backdrop.walls.size)
    }

    @Test
    fun `shapes sent by the server replace the drawn layout`() {
        assertTrue(TestData.serverStore.shelfUnits.isNotEmpty())
        assertNull(demoBackdropFor(TestData.serverStore))
    }
}
