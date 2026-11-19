package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.domain.navigation.RouteOptimizer
import nl.fontys.foodcompass.domain.navigation.ShoppingRoutePlanner
import nl.fontys.foodcompass.domain.navigation.StoreGraph
import nl.fontys.foodcompass.ui.navigation.NavigationUiState
import nl.fontys.foodcompass.ui.navigation.HandledItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteOptimizerTest {

    /** The example from "Store Layout and Navigation Data": 1-2 (5), 2-3 (4), 2-4 (8), 3-5 (3). */
    private val exampleGraph = StoreGraph(
        listOf(Connection(1, 1, 2, 5f), Connection(2, 2, 3, 4f), Connection(3, 2, 4, 8f), Connection(4, 3, 5, 3f)),
    )

    @Test
    fun `dijkstra follows the connections table`() {
        val paths = exampleGraph.shortestPathsFrom(1)
        assertEquals(13f, paths.distanceTo(4), 0.001f)
        assertEquals(listOf(1, 2, 4), paths.pathTo(4))
        assertEquals(listOf(1, 2, 3, 5), paths.pathTo(5))
        assertNull(paths.pathTo(42))
    }

    @Test
    fun `exact optimizer is never longer than any other order`() {
        val optimizer = RouteOptimizer(StoreGraph(TestData.store.connections))
        val start = TestData.store.entrancePointId
        val end = TestData.store.checkoutPointId
        val targets = listOf("S14", "S22", "S33", "S43", "S12").map(TestData::shelf)

        val best = optimizer.optimize(start, targets, end)
        permutations(targets).forEach { order ->
            assertTrue(best.distance <= optimizer.evaluate(start, order, end).distance + 0.001f)
        }
        assertEquals(targets.toSet(), best.order.toSet())
        assertEquals(start, best.path.first())
        assertEquals(end, best.path.last())
    }

    @Test
    fun `heuristic handles long lists`() {
        val store = TestData.store
        val optimizer = RouteOptimizer(StoreGraph(store.connections))
        val shelves = store.points.filter { it.name.startsWith("Shelf") }.map { it.id }
        val route = optimizer.optimize(store.entrancePointId, shelves, store.checkoutPointId)
        assertEquals(shelves.toSet(), route.order.toSet())
        assertTrue(route.distance < optimizer.evaluate(store.entrancePointId, shelves.shuffled(java.util.Random(1)), store.checkoutPointId).distance)
    }

    @Test
    fun `optimized order differs from and beats an aisle-by-aisle walk (project goal 2)`() {
        val store = TestData.store
        val planner = ShoppingRoutePlanner(store, NearExpiryRecommender(store, TestData.today))
        val list = listOf(
            "Milk", "Apples", "Spaghetti", "Chicken breast", "Whole wheat bread",
            "Eggs", "Onions", "Frozen peas", "Tomatoes", "Rolled oats",
        ).map { ShoppingItem(TestData.productId(it)) }
        val plan = planner.plan(store.entrancePointId, list)

        assertTrue(plan.comparison.aisleByAisleOrderDiffers)
        assertTrue(plan.comparison.optimizedMetres < plan.comparison.aisleByAisleMetres)
        assertTrue(plan.stops.last().isCheckout)
        assertEquals(list.size, plan.stops.sumOf { it.items.size })
        plan.stops.forEach { assertTrue(it.directions.isNotBlank()) }
    }

    @Test
    fun `last product leaves a checkout leg until explicit confirmation`() {
        val store = TestData.store
        val product = store.products.first()
        val item = ShoppingItem(product.id)
        val planner = ShoppingRoutePlanner(store, NearExpiryRecommender(store, TestData.today))
        val start = store.shelfOf(product)!!
        val plan = planner.plan(start.id, emptyList())
        val stop = plan.stops.single()
        assertTrue(stop.isCheckout)
        assertEquals(store.checkoutPointId, stop.point.id)
        assertEquals(start.id, stop.pathFromPrevious.first().id)
        assertEquals(store.checkoutPointId, stop.pathFromPrevious.last().id)
        assertTrue(stop.distanceFromPrevious > 0f)

        val state = NavigationUiState(store, plan = plan, position = start, totalItems = 1,
            collected = listOf(HandledItem(product, item, product.price)))
        assertTrue(state.allHandled)
        assertFalse(state.shoppingCompleted)
        assertEquals(stop, state.nextStop)
        assertNull(state.copy(position = store.pointsById[store.entrancePointId]).nextStop)
        assertTrue(state.copy(checkoutConfirmed = true).shoppingCompleted)
        assertNull(state.copy(checkoutConfirmed = true).nextStop)
        assertFalse(state.copy(collected = emptyList(), checkoutConfirmed = false).shoppingCompleted)
    }

    @Test
    fun `checkout at current position still has an arrival stop`() {
        val store = TestData.store
        val planner = ShoppingRoutePlanner(store, NearExpiryRecommender(store, TestData.today))
        val checkout = planner.plan(store.checkoutPointId, emptyList()).stops.single()
        assertTrue(checkout.isCheckout)
        assertEquals(0f, checkout.distanceFromPrevious, 0.001f)
    }

    private fun <T> permutations(list: List<T>): List<List<T>> =
        if (list.size <= 1) listOf(list)
        else list.flatMap { head -> permutations(list - head).map { listOf(head) + it } }
}
