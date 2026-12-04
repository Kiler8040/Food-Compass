package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.navigation.PaceLearner
import nl.fontys.foodcompass.domain.navigation.PositionSnapper
import nl.fontys.foodcompass.domain.navigation.RouteOptimizer
import nl.fontys.foodcompass.domain.navigation.ShoppingPace
import nl.fontys.foodcompass.domain.navigation.ShoppingTimeEstimator
import nl.fontys.foodcompass.domain.navigation.StoreGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AisleWalkwaysAndPaceTest {

    /** The store as the server sends it: walkways, back row and row links all come from the database. */
    private val serverStore: Store get() = TestData.serverStore

    private fun distance(store: Store, from: Int, to: Int) = RouteOptimizer(StoreGraph(store.connections)).distance(from, to)

    @Test
    fun `the next aisle is reached along the side walkway instead of back through the centre`() {
        assertTrue("was ${distance(serverStore, 10, 12)}", distance(serverStore, 10, 12) < 6.5f)
        // Left and right walkway: front, 5 aisles, back = 7 points each
        assertEquals(14, serverStore.points.count { it.type == PointType.JUNCTION })
    }

    @Test
    fun `the back row in Drinks and Frozen holds drinks, fish and frozen food`() {
        val row = serverStore.points.filter { it.type == PointType.SHELF && it.y == 1.8f }
        assertEquals(listOf(26, 27, 28, 29), row.map { it.id }.sorted())
        assertTrue(row.all { it.zoneId == "15" })
        val rowIds = row.map { it.id }.toSet()
        assertEquals(setOf("Drinks", "Fish", "Frozen"),
            serverStore.products.filter { it.shelfPointId in rowIds }.map { it.category }.toSet())
        assertEquals(27, serverStore.products.first { it.name == "Frozen pizza" }.shelfPointId)
        assertTrue(distance(serverStore, 24, 28) < 20f)
    }

    @Test
    fun `a row is joined to the aisle behind it as well, so the route does not go back to the beacon in front`() {
        assertEquals(2.08f, distance(serverStore, 9, 14), 0.05f) // 9 → 4 → 14
        // The back row is not joined to the exit behind it
        assertTrue(serverStore.connections.none { setOf(it.from, it.to) == setOf(27, 25) })
    }

    @Test
    fun `after a pick the shelf is kept when the neighbouring zone is detected`() {
        val store = serverStore
        // Picked at 11 (zone 11), next stop 8 in the same row; beacon 4 (zone 12) is 2.9 m away.
        assertEquals(null, PositionSnapper.onZoneChange(store, 11, atConfirmedShelf = true, beaconPointId = 4, legPath = listOf(11, 10, 9, 8)))
        // Without a confirmed shelf the old rule applies: the dot goes to the beacon point.
        assertEquals(PositionSnapper.Snap(4, snappedToRoute = false),
            PositionSnapper.onZoneChange(store, 11, atConfirmedShelf = false, beaconPointId = 4, legPath = listOf(11, 10, 9, 8)))
    }

    @Test
    fun `after a pick the dot only moves forward along the leg`() {
        val store = serverStore
        // Picked at 9, walking 9 → 4 → 14: zone 12 puts the dot on beacon point 4, ahead on the leg.
        assertEquals(PositionSnapper.Snap(4, snappedToRoute = true),
            PositionSnapper.onZoneChange(store, 9, atConfirmedShelf = true, beaconPointId = 4, legPath = listOf(9, 4, 14)))
        // A zone far from the shelf and off the leg still moves the dot to its beacon point.
        assertEquals(PositionSnapper.Snap(6, snappedToRoute = false),
            PositionSnapper.onZoneChange(store, 9, atConfirmedShelf = true, beaconPointId = 6, legPath = listOf(9, 4, 14)))
    }

    @Test
    fun `pace without measurements uses typical values`() {
        val pace = PaceLearner().pace()
        assertEquals(ShoppingPace(), pace)
        // 9 m at 0.9 m/s + 2 products × 20 s, no checkout queue
        assertEquals(50, ShoppingTimeEstimator.estimateSeconds(9f, listOf(ShoppingItem(1), ShoppingItem(2)), pace))
    }

    @Test
    fun `pace follows a faster shopper`() {
        var learner = PaceLearner()
        // Walks 1.25 m/s (0.8 s/m) and needs 8 s per product
        listOf(4f to 1, 9f to 2, 6f to 1, 12f to 1, 3f to 3, 8f to 1).forEach { (m, n) ->
            learner = learner.record(m, n, m * 0.8f + n * 8f)
        }
        val pace = learner.pace()
        assertEquals(6, pace.samples)
        assertTrue("seconds per product ${pace.secondsPerProduct}", pace.secondsPerProduct < 13f)
        assertTrue("seconds per metre ${pace.secondsPerMetre}", pace.secondsPerMetre < 1.0f)
    }

    @Test
    fun `impossible measurements are ignored`() {
        val learner = PaceLearner()
        assertSame(learner, learner.record(9f, 1, 1f)) // tapped Picked without walking
        assertSame(learner, learner.record(9f, 1, 1200f)) // app left open for 20 minutes
        assertSame(learner, learner.record(5f, 0, 20f)) // no product handled
    }
}
