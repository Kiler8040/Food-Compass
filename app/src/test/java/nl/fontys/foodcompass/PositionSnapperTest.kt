package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.domain.navigation.PositionSnapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design document 3.3 – the two snapping cases, on the 9 × 12 m classroom layout. */
class PositionSnapperTest {
    private val store = TestData.store
    private fun beacon(number: Int) =
        store.points.first { it.type == PointType.BEACON && it.name.startsWith("Beacon B$number") }.id

    @Test
    fun `beacon close to the route - dot snaps onto the route`() {
        // route walks along aisle 3 past S32, which is 0.75 m from beacon B3
        val route = listOf(TestData.shelf("S31"), TestData.shelf("S32"))
        val snap = PositionSnapper.snap(store, beacon(3), route)
        assertTrue(snap.snappedToRoute)
        assertEquals(TestData.shelf("S32"), snap.pointId)
    }

    @Test
    fun `route in the next aisle is not used - dot snaps to the beacon point`() {
        // aisle 2 is only 2.1 m from beacon B3, but it is another zone
        val route = listOf(TestData.shelf("S23"), TestData.shelf("S24"))
        val snap = PositionSnapper.snap(store, beacon(3), route)
        assertFalse(snap.snappedToRoute)
        assertEquals(beacon(3), snap.pointId)
    }

    @Test
    fun `beacon far from the route - dot snaps to the beacon point`() {
        val route = listOf(TestData.shelf("S11"), TestData.shelf("S12"))
        val snap = PositionSnapper.snap(store, beacon(5), route)
        assertFalse(snap.snappedToRoute)
        assertEquals(beacon(5), snap.pointId)
    }
}
