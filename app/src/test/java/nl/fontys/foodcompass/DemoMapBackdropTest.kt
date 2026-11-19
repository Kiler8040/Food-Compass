package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.ui.components.demoBackdropFor
import org.junit.Assert.*
import org.junit.Test

class DemoMapBackdropTest {
    @Test
    fun `old shelves are restored around the new centre passage without modifying store data`() {
        val original = TestData.store
        val points = listOf(1.8f, 3.3f, 4.8f, 6.3f).flatMap { x ->
            listOf(3.8f, 5.8f, 7.8f, 9.8f).map { y -> x to y }
        }.mapIndexed { i, (x, y) -> MapPoint(i + 8, PointType.SHELF, "Pickup", x, y, null) } +
            listOf(
                MapPoint(24, PointType.ENTRANCE, "Entrance", 4.5f, 11.7f, null),
                MapPoint(25, PointType.CHECKOUT, "Exit", 4.5f, 0.3f, null),
            )
        val store = original.copy(name = "Demo Store", entrancePointId = 24, checkoutPointId = 25,
            points = points, shelfUnits = emptyList(), walls = emptyList(), connections = emptyList())
        val backdrop = requireNotNull(demoBackdropFor(store, original))
        assertEquals(16, backdrop.shelves.size)
        assertEquals(5, backdrop.bands.size)
        assertTrue(backdrop.shelves.all { it.x + it.width <= 4f || it.x >= 5f })
        assertTrue(backdrop.shelves.all { it.label == null })
        assertTrue(store.shelfUnits.isEmpty())
        assertTrue(store.connections.isEmpty())
        assertNull(demoBackdropFor(store.copy(name = "Another store"), original))
        assertNull(demoBackdropFor(original, original))
    }
}
