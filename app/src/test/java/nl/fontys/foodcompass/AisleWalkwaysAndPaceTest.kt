package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.data.source.BackRowLayout
import nl.fontys.foodcompass.ui.components.demoBackdropFor
import nl.fontys.foodcompass.domain.navigation.AisleWalkways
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
import kotlin.math.hypot

class AisleWalkwaysAndPaceTest {

    /** Same points and connections as GET /api/stores/1/data on 2026-11-23. */
    private val serverStore: Store = run {
        val points = mutableListOf(
            MapPoint(24, PointType.ENTRANCE, "Entrance", 4.5f, 11.7f, "11"),
            MapPoint(25, PointType.CHECKOUT, "Exit", 4.5f, 0.3f, "15"),
        )
        listOf(10.8f, 8.8f, 6.8f, 4.8f, 2.8f).forEachIndexed { i, y ->
            points += MapPoint(3 + i, PointType.BEACON, "Beacon ${3 + i}", 4.5f, y, "${11 + i}")
        }
        val rows = listOf(
            9.8f to listOf(8 to 6.3f, 9 to 4.8f, 10 to 3.3f, 11 to 1.8f),
            7.8f to listOf(12 to 1.8f, 13 to 3.3f, 14 to 4.8f, 15 to 6.3f),
            5.8f to listOf(16 to 6.3f, 17 to 4.8f, 18 to 3.3f, 19 to 1.8f),
            3.8f to listOf(20 to 1.8f, 21 to 3.3f, 22 to 4.8f, 23 to 6.3f),
        )
        rows.forEachIndexed { r, (y, shelves) ->
            shelves.forEach { (id, x) -> points += MapPoint(id, PointType.SHELF, "Pickup point $id", x, y, "${11 + r}") }
        }
        val byId = points.associateBy { it.id }
        val pairs = listOf(
            24 to 3, 3 to 4, 4 to 5, 5 to 6, 6 to 7, 7 to 25,
            3 to 9, 8 to 9, 9 to 10, 10 to 11,
            4 to 14, 12 to 13, 13 to 14, 14 to 15,
            5 to 17, 16 to 17, 17 to 18, 18 to 19,
            6 to 22, 20 to 21, 21 to 22, 22 to 23,
        )
        Store(
            id = 1, name = "Demo Store", address = "", imagePath = null, width = 9f, height = 12f,
            entrancePointId = 24, checkoutPointId = 25, beaconMajor = 1,
            zones = emptyList(), shelfUnits = emptyList(), points = points,
            connections = pairs.mapIndexed { i, (a, b) ->
                Connection(i + 1, a, b, hypot(byId.getValue(a).x - byId.getValue(b).x, byId.getValue(a).y - byId.getValue(b).y))
            },
            products = emptyList(), batches = emptyList(),
            beacons = (0 until 5).map { i -> Beacon(16 + i, "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D", 1, i + 1, "${11 + i}", 3 + i) },
        )
    }

    private fun distance(store: Store, from: Int, to: Int) = RouteOptimizer(StoreGraph(store.connections)).distance(from, to)

    @Test
    fun `next aisle is reached along the side walkway instead of back through the centre`() {
        val completed = AisleWalkways.complete(serverStore)
        val before = distance(serverStore, 10, 12)
        val after = distance(completed, 10, 12)
        assertEquals(8.58f, before, 0.05f) // 10 → 9 → beacon → beacon → 14 → 13 → 12
        assertTrue("expected the left walkway to be shorter, was $after", after < 6.5f)
        // Left and right walkway: front, 4 aisles, back = 6 points each
        assertEquals(12, completed.points.count { it.type == PointType.JUNCTION })
    }

    @Test
    fun `zone B5 gets a fifth row with drinks, fish and frozen food`() {
        val extended = BackRowLayout.extend(serverStore)
        val row = extended.points.filter { it.type == PointType.SHELF && it.y == BackRowLayout.ROW_Y }
        assertEquals(listOf(26, 27, 28, 29), row.map { it.id })
        assertTrue(row.all { it.zoneId == "15" })
        assertEquals(setOf("Drinks", "Fish", "Frozen"), extended.products.map { it.category }.toSet())
        assertEquals(27, extended.products.first { it.name == "Frozen pizza" }.shelfPointId)
        // Reachable from the entrance and on the way to the exit
        assertTrue(distance(extended, 24, 28) < 20f)
        // Applying it twice changes nothing
        assertSame(extended, BackRowLayout.extend(extended))
        // With the walkways: back, 5 aisles, front on each side
        assertEquals(14, AisleWalkways.complete(extended).points.count { it.type == PointType.JUNCTION })
        // The illustrative map draws all 20 sections
        val zones = listOf(10.8f, 8.8f, 6.8f, 4.8f, 2.8f).mapIndexed { i, y ->
            Zone((11 + i).toString(), "Zone B${i + 1}", 0xFF64748BL, 4.5f, y, 0f, 0f)
        }
        assertEquals(20, demoBackdropFor(extended.copy(zones = zones))?.shelves?.size)
    }

    @Test
    fun `a row is joined to the aisle behind it as well, so the route does not go back to the beacon in front`() {
        val linked = AisleWalkways.linkBothAisles(serverStore)
        val added = linked.connections.drop(serverStore.connections.size).map { setOf(it.from, it.to) }.toSet()
        assertEquals(setOf(setOf(9, 4), setOf(14, 5), setOf(17, 6), setOf(22, 7)), added)
        val completed = AisleWalkways.complete(serverStore)
        assertEquals(4.08f, distance(serverStore, 9, 14), 0.05f) // 9 → 3 → 4 → 14
        assertEquals(2.08f, distance(completed, 9, 14), 0.05f) // 9 → 4 → 14
        assertTrue(distance(completed, 8, 15) < distance(serverStore, 8, 15) - 1.9f)
        // Applying it twice adds nothing
        assertSame(linked, AisleWalkways.linkBothAisles(linked))
        // The back row is not joined to the exit behind it
        val back = AisleWalkways.complete(BackRowLayout.extend(serverStore))
        assertTrue(back.connections.none { setOf(it.from, it.to) == setOf(27, 25) })
    }

    @Test
    fun `after a pick the shelf is kept when the neighbouring zone is detected`() {
        val store = AisleWalkways.complete(serverStore)
        // Picked at 11 (zone 11), next stop 8 in the same row; beacon 4 (zone 12) is 2.9 m away.
        assertEquals(null, PositionSnapper.onZoneChange(store, 11, atConfirmedShelf = true, beaconPointId = 4, legPath = listOf(11, 10, 9, 8)))
        // Without a confirmed shelf the old rule applies: the dot goes to the beacon point.
        assertEquals(PositionSnapper.Snap(4, snappedToRoute = false),
            PositionSnapper.onZoneChange(store, 11, atConfirmedShelf = false, beaconPointId = 4, legPath = listOf(11, 10, 9, 8)))
    }

    @Test
    fun `after a pick the dot only moves forward along the leg`() {
        val store = AisleWalkways.complete(serverStore)
        // Picked at 9, walking 9 → 4 → 14: zone 12 puts the dot on beacon point 4, ahead on the leg.
        assertEquals(PositionSnapper.Snap(4, snappedToRoute = true),
            PositionSnapper.onZoneChange(store, 9, atConfirmedShelf = true, beaconPointId = 4, legPath = listOf(9, 4, 14)))
        // A zone far from the shelf and off the leg still moves the dot to its beacon point.
        assertEquals(PositionSnapper.Snap(6, snappedToRoute = false),
            PositionSnapper.onZoneChange(store, 9, atConfirmedShelf = true, beaconPointId = 6, legPath = listOf(9, 4, 14)))
    }

    @Test
    fun `stores that model their own walkways are not changed`() {
        assertSame(TestData.store, AisleWalkways.complete(TestData.store))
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
