package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.domain.navigation.PositionSnapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design document 3.3 – the two snapping cases. */
class PositionSnapperTest {
    private val store = TestData.store
    private fun beacon(letter: Char) = store.points.first { it.type == PointType.BEACON && it.name.startsWith("Beacon $letter") }.id

    @Test
    fun `beacon close to the route - dot snaps onto the route`() {
        // route walks up aisle C past shelf C3 (13 m) – the C beacon (10 m) is 3 m away
        val route = listOf(TestData.shelf("C4"), TestData.shelf("C3"))
        val snap = PositionSnapper.snap(store, beacon('C'), route)
        assertTrue(snap.snappedToRoute)
        assertEquals(TestData.shelf("C3"), snap.pointId)
    }

    @Test
    fun `beacon off the route - dot snaps to the beacon point`() {
        val route = listOf(TestData.shelf("A1"), TestData.shelf("A2"))
        val snap = PositionSnapper.snap(store, beacon('E'), route)
        assertFalse(snap.snappedToRoute)
        assertEquals(beacon('E'), snap.pointId)
    }
}
