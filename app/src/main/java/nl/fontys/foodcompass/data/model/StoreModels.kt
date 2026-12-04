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

/** Category of a product the store server sends without one. */
const val UNCATEGORIZED = "Uncategorized"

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
    /** What is sold in this zone, from the store server. */
    val description: String? = null,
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
    /**
     * Pieces that can still be sold (expired stock is not counted), from the store server.
     * Null when the server does not send stock.
     */
    val stock: Int? = null,
) {
    val soldOut: Boolean get() = stock == 0
}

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
    /** Set when the store server could not be reached and a saved copy is shown, e.g. "Offline – saved copy from …". */
    val offlineNote: String? = null,
) {
    val pointsById: Map<Int, MapPoint> = points.associateBy { it.id }
    val productsById: Map<Int, Product> = products.associateBy { it.id }
    val zonesById: Map<String, Zone> = zones.associateBy { it.id }
    val batchesByProduct: Map<Int, List<ProductBatch>> = batches.groupBy { it.productId }

    fun zoneOf(product: Product): Zone? = pointsById[product.shelfPointId]?.zoneId?.let(zonesById::get)
    fun shelfOf(product: Product): MapPoint? = pointsById[product.shelfPointId]
    fun beaconPointFor(zoneId: String): Int? = beacons.firstOrNull { it.zoneId == zoneId }?.pointId
    fun zoneAt(x: Float, y: Float): Zone? = zones.firstOrNull { it.contains(x, y) }

    /**
     * Zone for a tap on the map: the zone under the finger, otherwise the closest zone.
     * Zones from the store server are often only an anchor point without a size, so a tap
     * would otherwise never hit them.
     */
    fun zoneNearest(x: Float, y: Float): Zone? = zoneAt(x, y) ?: zones.minByOrNull { zone ->
        val dx = maxOf(zone.x - x, 0f, x - (zone.x + zone.width))
        val dy = maxOf(zone.y - y, 0f, y - (zone.y + zone.height))
        dx * dx + dy * dy
    }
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
