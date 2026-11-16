package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.domain.deals.Alternative
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender

data class StopItem(val product: Product, val item: ShoppingItem, val deal: Deal?)

/** One place where the customer stops: a shelf with one or more products, or the checkout. */
data class RouteStop(
    val point: MapPoint,
    val zone: Zone?,
    val items: List<StopItem>,
    val distanceFromPrevious: Float,
    /** Points walked from the previous stop (or start) to this stop, for drawing and directions. */
    val pathFromPrevious: List<MapPoint>,
    val directions: String,
) {
    val isCheckout: Boolean get() = point.type == PointType.CHECKOUT
}

/** Proof for project goal 2: the optimized order is shorter than a simple aisle-by-aisle walk. */
data class RouteComparison(
    val optimizedMetres: Float,
    val aisleByAisleMetres: Float,
    val listOrderMetres: Float,
    val aisleByAisleOrderDiffers: Boolean,
) {
    val savedVsAisleMetres: Float get() = (aisleByAisleMetres - optimizedMetres).coerceAtLeast(0f)
    val savedVsAislePercent: Int
        get() = if (aisleByAisleMetres <= 0f) 0 else (savedVsAisleMetres / aisleByAisleMetres * 100).toInt()
}

data class RoutePlan(
    val start: MapPoint,
    val stops: List<RouteStop>,
    val totalMetres: Float,
    val estimatedSeconds: Int,
    val comparison: RouteComparison,
    val dealsOnRoute: List<Deal>,
    val alternatives: List<Alternative>,
    /** Products whose shelf cannot be reached or that are unknown in this store. */
    val unavailable: List<Product>,
)

/**
 * Builds the complete navigation output for a shopping list:
 * optimized stop order → step-by-step directions → near-expiry suggestions → time estimate.
 */
class ShoppingRoutePlanner(
    private val store: Store,
    private val recommender: NearExpiryRecommender,
) {
    private val optimizer = RouteOptimizer(StoreGraph(store.connections))

    /**
     * @param items products still to collect
     * @param alreadyInTrolley products already handled – never suggested again as a deal
     */
    fun plan(
        startPointId: Int,
        items: List<ShoppingItem>,
        endAtCheckout: Boolean = true,
        alreadyInTrolley: Set<Int> = emptySet(),
    ): RoutePlan {
        val start = store.pointsById.getValue(startPointId)
        val end = if (endAtCheckout) store.checkoutPointId else null

        val known = items.mapNotNull { item -> store.productsById[item.productId]?.let { it to item } }
        val byShelf: Map<Int, List<Pair<Product, ShoppingItem>>> = known.groupBy { it.first.shelfPointId }

        val optimized = optimizer.optimize(startPointId, byShelf.keys, end)
        // Naive walk: zone after zone in the order of the store data, each from left to right
        val zoneOrder = store.zones.withIndex().associate { (index, zone) -> zone.id to index }
        val aisleOrder = byShelf.keys
            .mapNotNull(store.pointsById::get)
            .sortedWith(compareBy<MapPoint> { zoneOrder[it.zoneId] ?: Int.MAX_VALUE }.thenBy { it.x }.thenBy { it.y })
            .map { it.id }
        val listOrder = known.map { it.first.shelfPointId }.distinct()

        val aisle = optimizer.evaluate(startPointId, aisleOrder, end)
        val inListOrder = optimizer.evaluate(startPointId, listOrder, end)

        val stops = buildStops(start, optimized, byShelf, end)
        val listedIds = known.map { it.first.id }.toSet()
        val unreachableProducts = optimized.unreachable.flatMap { shelf -> byShelf[shelf].orEmpty().map { it.first } }

        return RoutePlan(
            start = start,
            stops = stops,
            totalMetres = optimized.distance,
            estimatedSeconds = ShoppingTimeEstimator.estimateSeconds(optimized.distance, items, endAtCheckout),
            comparison = RouteComparison(
                optimizedMetres = optimized.distance,
                aisleByAisleMetres = aisle.distance,
                listOrderMetres = inListOrder.distance,
                aisleByAisleOrderDiffers = aisle.order != optimized.order,
            ),
            dealsOnRoute = recommender.dealsAlongPath(optimized.path, excludeProductIds = listedIds + alreadyInTrolley),
            alternatives = recommender.alternativesFor(items),
            unavailable = unreachableProducts,
        )
    }

    private fun buildStops(
        start: MapPoint,
        route: OrderedRoute,
        byShelf: Map<Int, List<Pair<Product, ShoppingItem>>>,
        end: Int?,
    ): List<RouteStop> {
        val stopIds = route.order + listOfNotNull(end?.takeIf { route.path.lastOrNull() == it })
        val stops = mutableListOf<RouteStop>()
        var pathIndex = 0
        var previous = start
        for (stopId in stopIds) {
            // Walk forward along the full path until we reach this stop.
            val segment = mutableListOf(previous)
            while (pathIndex < route.path.size && route.path[pathIndex] != stopId) {
                store.pointsById[route.path[pathIndex]]?.let { if (it.id != segment.last().id) segment += it }
                pathIndex++
            }
            val point = store.pointsById.getValue(stopId)
            if (segment.last().id != point.id) segment += point
            pathIndex++

            val distance = optimizer.distance(previous.id, stopId)
            stops += RouteStop(
                point = point,
                zone = point.zoneId?.let(store.zonesById::get),
                items = byShelf[stopId].orEmpty().map { (product, item) ->
                    StopItem(product, item, recommender.dealFor(product.id))
                },
                distanceFromPrevious = distance,
                pathFromPrevious = segment,
                directions = DirectionsBuilder.describe(segment),
            )
            previous = point
        }
        return stops
    }
}

/** "Estimated shopping time" (Should Have): walking time + time to pick products + checkout. */
object ShoppingTimeEstimator {
    /** Average walking speed with a trolley, in m/s. */
    const val WALKING_SPEED = 0.9f
    const val SECONDS_PER_PRODUCT = 20
    const val SECONDS_PER_EXTRA_UNIT = 4
    const val CHECKOUT_SECONDS = 120

    fun estimateSeconds(distanceMetres: Float, items: List<ShoppingItem>, includeCheckout: Boolean = true): Int {
        val walking = distanceMetres / WALKING_SPEED
        val picking = items.sumOf { SECONDS_PER_PRODUCT + (it.quantity - 1).coerceAtLeast(0) * SECONDS_PER_EXTRA_UNIT }
        return (walking + picking + if (includeCheckout) CHECKOUT_SECONDS else 0).toInt()
    }
}
