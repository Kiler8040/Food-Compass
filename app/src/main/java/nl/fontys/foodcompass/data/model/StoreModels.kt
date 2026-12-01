package nl.fontys.foodcompass.data.model

import java.time.LocalDate

/*
 * Domain model of one supermarket. It mirrors the tables described in
 * "Store Layout and Navigation Data": points, connections, products, devices (beacons).
 * Coordinates are in metres on the floor plan, (0,0) = top-left corner, y grows towards the entrance.
 */

/** Point types from the design document: shelf, junction, entrance, beacon (+ checkout). */
enum class PointType { ENTRANCE, CHECKOUT, JUNCTION, SHELF, BEACON }

data class MapPoint(
    val id: Int,
    val type: PointType,
    val name: String,
    val x: Float,
    val y: Float,
    val zoneId: String?,
)

/** A walkable connection between two points. Connections are walkable in both directions. */
data class Connection(val id: Int, val from: Int, val to: Int, val distance: Float)

data class Zone(
    val id: String,
    val name: String,
    /** ARGB colour, used to draw the zone on the map. */
    val color: Long,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    /** Where the zone name is drawn on the map (metres); null = centred along the top of the zone. */
    val labelX: Float? = null,
    val labelY: Float? = null,
) {
    fun contains(px: Float, py: Float): Boolean =
        width > 0f && height > 0f && px >= x && px <= x + width && py >= y && py <= y + height
}

/** Side of a shelf section that customers take products from. */
enum class Side { N, E, S, W }

/** Display-only rectangle (shelf section, checkout counter). Never used for routing. */
data class Rect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    /** Section code printed on the map, e.g. "S11". */
    val label: String? = null,
    /** Drawn as a thick edge, like on the printed store map. */
    val front: Side? = null,
)

/** Display-only wall segment (outer walls with entrance/exit gaps, partitions). */
data class Wall(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

data class Product(
    val id: Int,
    val name: String,
    val category: String,
    val price: Double,
    val unit: String,
    val shelfPointId: Int,
    val keywords: List<String>,
    /** Complementary products ("syrup when you buy pancakes"). */
    val pairsWith: List<Int>,
    /** Products that can replace this one (used for discounted near-expiry alternatives). */
    val substitutes: List<Int> = emptyList(),
)

/** Expiry dates are stored per batch: two batches of the same product can expire on different days. */
data class ProductBatch(
    val id: String,
    val productId: Int,
    val expiryDate: LocalDate,
    val quantity: Int,
    val discountPercent: Int,
)

/** iBeacon identity: shared UUID for Food Compass, major = store, minor = beacon. */
data class Beacon(
    val id: Int,
    val uuid: String,
    val major: Int,
    val minor: Int,
    val zoneId: String,
    /** Point where the beacon is installed; used as the customer position for that zone. */
    val pointId: Int,
) {
    val key: String get() = beaconKey(uuid, major, minor)
}

fun beaconKey(uuid: String, major: Int, minor: Int) = "${uuid.uppercase()}/$major/$minor"

data class Store(
    val id: Int,
    val name: String,
    val address: String,
    /** Floor-plan image (display only, path inside assets). Null → the map is drawn from the data. */
    val imagePath: String?,
    val width: Float,
    val height: Float,
    val entrancePointId: Int,
    val checkoutPointId: Int,
    val beaconMajor: Int,
    val zones: List<Zone>,
    val shelfUnits: List<Rect>,
    val walls: List<Wall> = emptyList(),
    val points: List<MapPoint>,
    val connections: List<Connection>,
    val products: List<Product>,
    val batches: List<ProductBatch>,
    val beacons: List<Beacon>,
    /** True when [batches] are the app's sample offers because the store sent no expiry/discount data. */
    val dealsAreSamples: Boolean = false,
) {
    val pointsById: Map<Int, MapPoint> = points.associateBy { it.id }
    val productsById: Map<Int, Product> = products.associateBy { it.id }
    val zonesById: Map<String, Zone> = zones.associateBy { it.id }
    val batchesByProduct: Map<Int, List<ProductBatch>> = batches.groupBy { it.productId }

    fun zoneOf(product: Product): Zone? = pointsById[product.shelfPointId]?.zoneId?.let(zonesById::get)
    fun shelfOf(product: Product): MapPoint? = pointsById[product.shelfPointId]
    fun beaconPointFor(zoneId: String): Int? = beacons.firstOrNull { it.zoneId == zoneId }?.pointId
    fun zoneAt(x: Float, y: Float): Zone? = zones.firstOrNull { it.contains(x, y) }
}

/** One line on the customer's shopping list. */
data class ShoppingItem(
    val productId: Int,
    val quantity: Int = 1,
    /** Free text, e.g. the name of the recipe. */
    val note: String? = null,
    /** Amounts requested by recipes, separate from the adjustable number of shopping items. */
    val recipeAmounts: List<String> = emptyList(),
) {
    val recipeAmountLabel: String?
        get() = recipeAmounts.filter { it.isNotBlank() }.joinToString(" + ").takeIf { it.isNotBlank() }
}
