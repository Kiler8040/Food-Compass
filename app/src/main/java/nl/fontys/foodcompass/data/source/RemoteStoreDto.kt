package nl.fontys.foodcompass.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ProductBatch
import nl.fontys.foodcompass.data.model.Rect
import nl.fontys.foodcompass.data.model.Side
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.UNCATEGORIZED
import nl.fontys.foodcompass.data.model.Wall
import nl.fontys.foodcompass.data.model.Zone
import java.time.LocalDate

/** Wire format of GET /api/stores/{id}/data-v2 (the old /data has the same shape without stock). */
@Serializable
data class RemoteStoreDto(
    val store: RemoteStoreInfoDto,
    val zones: List<RemoteZoneDto>,
    val beacons: List<RemoteBeaconDto>,
    val products: List<RemoteProductDto>,
    @SerialName("navigation_points") val points: List<RemotePointDto>,
    @SerialName("navigation_connections") val connections: List<RemoteConnectionDto> = emptyList(),
    /**
     * Stock that can still be sold, one row per delivery, with expiry date and discount. Null when the
     * server does not send stock; the app then shows no offers and no stock.
     */
    val batches: List<RemoteBatchDto>? = null,
    @SerialName("shelf_units") val shelfUnits: List<RemoteShelfUnitDto> = emptyList(),
    val walls: List<RemoteWallDto> = emptyList(),
    @SerialName("_missing") val missing: List<String> = emptyList(),
)

@Serializable
data class RemoteStoreInfoDto(
    @SerialName("store_id") val id: Int,
    val name: String,
    @SerialName("storedimension_x") val width: Float,
    @SerialName("storedimension_y") val height: Float,
)

@Serializable
data class RemoteZoneDto(
    @SerialName("zone_id") val id: Int,
    @SerialName("store_id") val storeId: Int,
    val name: String,
    @SerialName("start_point_id") val startPointId: Int,
    val x: Float,
    val y: Float,
    val description: String? = null,
    /** "#RRGGBB" */
    val color: String? = null,
    @SerialName("area_x") val areaX: Float? = null,
    @SerialName("area_y") val areaY: Float? = null,
    @SerialName("area_width") val areaWidth: Float? = null,
    @SerialName("area_height") val areaHeight: Float? = null,
    @SerialName("label_x") val labelX: Float? = null,
    @SerialName("label_y") val labelY: Float? = null,
)

@Serializable
data class RemoteBeaconDto(
    @SerialName("beacon_id") val id: Int,
    @SerialName("store_id") val storeId: Int,
    val uuid: String,
    val major: Int,
    val minor: Int,
    @SerialName("zone_id") val zoneId: Int,
)

@Serializable
data class RemotePointDto(
    @SerialName("point_id") val id: Int,
    @SerialName("store_id") val storeId: Int,
    @SerialName("point_type") val type: String,
    val x: Float,
    val y: Float,
    @SerialName("zone_id") val zoneId: Int? = null,
)

/** Expected connection contract; the captured server response had no connection records. */
@Serializable
data class RemoteConnectionDto(
    @SerialName("connection_id") val id: Int,
    @SerialName("from_point_id") val from: Int,
    @SerialName("to_point_id") val to: Int,
    val distance: Float,
    @SerialName("store_id") val storeId: Int? = null,
)

@Serializable
data class RemoteProductDto(
    @SerialName("product_id") val id: Int,
    @SerialName("store_id") val storeId: Int,
    val name: String,
    val category: String? = null,
    val price: Double,
    val unit: String? = null,
    @SerialName("pickup_point_id") val pickupPointId: Int,
    val keywords: List<String> = emptyList(),
    val substitutes: List<Int> = emptyList(),
    @SerialName("pairs_with") val pairsWith: List<Int> = emptyList(),
    /** Stock that can still be sold; only meaningful when the response has batches. */
    val quantity: Int? = null,
)

/**
 * One delivery of a product that can still be sold, e.g.
 * {"batch_id": 7, "product_id": 1, "expiry_date": "2026-11-30", "quantity": 6, "discount_percent": 35}.
 * discount_percent is the discount the database worked out from the expiry date.
 */
@Serializable
data class RemoteBatchDto(
    @SerialName("batch_id") val id: Int,
    @SerialName("product_id") val productId: Int,
    /** Null for a delivery that does not expire; such a delivery is never a near-expiry offer. */
    @SerialName("expiry_date") val expiryDate: String? = null,
    val quantity: Int,
    @SerialName("discount_percent") val discountPercent: Int? = null,
)

@Serializable
data class RemoteShelfUnitDto(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val label: String? = null,
    /** N, E, S or W: the side customers take products from. */
    val front: String? = null,
)

@Serializable
data class RemoteWallDto(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/** "#43A047" → 0xFF43A047; null or invalid → the neutral zone colour. */
internal fun zoneColor(hex: String?): Long =
    hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000L or it } ?: 0xFF64748BL

fun RemoteStoreDto.toDomain(): Store {
    require(store.width > 0 && store.height > 0 && store.width.isFinite() && store.height.isFinite()) {
        "Invalid store dimensions"
    }
    require(zones.all { it.storeId == store.id } && beacons.all { it.storeId == store.id } &&
        products.all { it.storeId == store.id } && points.all { it.storeId == store.id } &&
        connections.all { it.storeId == null || it.storeId == store.id }) {
        "Store response contains records from another store"
    }
    require(zones.map { it.id }.distinct().size == zones.size) { "Duplicate zone IDs" }
    require(zones.map { it.startPointId }.distinct().size == zones.size) { "Duplicate zone start points" }
    val zonesById = zones.associateBy { it.id }
    val zoneByStart = zones.associateBy { it.startPointId }
    val mappedPoints = points.map { p ->
        require(p.x in 0f..store.width && p.y in 0f..store.height) { "Point ${p.id} is outside the store" }
        val type = when (p.type.lowercase()) {
            "entrance" -> PointType.ENTRANCE
            // The existing route planner ends at CHECKOUT. The server labels its end point EXIT.
            "exit", "checkout" -> PointType.CHECKOUT
            "shelf" -> PointType.SHELF
            "beacon" -> PointType.BEACON
            "junction" -> PointType.JUNCTION
            else -> error("Unknown navigation point type: ${p.type}")
        }
        val zone = p.zoneId?.let { zonesById[it] ?: error("Unknown zone $it") } ?: zoneByStart[p.id]
        MapPoint(
            id = p.id, type = type,
            name = when (p.type.lowercase()) {
                "exit" -> "Exit"
                "checkout" -> "Checkout"
                "entrance" -> "Entrance"
                "shelf" -> "Pickup point ${p.id}"
                "junction" -> zone?.name ?: "Walkway"
                else -> zone?.name ?: "Point ${p.id}"
            },
            x = p.x, y = p.y, zoneId = zone?.id?.toString(),
        )
    }
    val entrance = mappedPoints.singleOrNull { it.type == PointType.ENTRANCE }
        ?: error("Store must provide one entrance")
    val checkout = mappedPoints.singleOrNull { it.type == PointType.CHECKOUT }
        ?: error("Store must provide one exit or checkout")
    val majors = beacons.map { it.major }.distinct()
    require(majors.size <= 1) { "Store has inconsistent beacon major numbers" }
    val mappedBeacons = beacons.map { b ->
        val zone = zonesById[b.zoneId] ?: error("Beacon ${b.id} has unknown zone ${b.zoneId}")
        // The response provides this relationship through zones.start_point_id,
        // not a point ID in the beacon object itself.
        Beacon(b.id, b.uuid, b.major, b.minor, zone.id.toString(), zone.startPointId)
    }
    return Store(
        id = store.id, name = store.name, address = "",
        // The server only supplies a map filename, not an image bundled in the app.
        imagePath = null, width = store.width, height = store.height,
        entrancePointId = entrance.id, checkoutPointId = checkout.id,
        beaconMajor = majors.singleOrNull() ?: store.id,
        // The zone area comes from the server; without it only the anchor is known (no invented rectangle).
        zones = zones.map { z ->
            val hasArea = z.areaX != null && z.areaY != null && (z.areaWidth ?: 0f) > 0f && (z.areaHeight ?: 0f) > 0f
            Zone(
                id = z.id.toString(), name = z.name, color = zoneColor(z.color),
                x = if (hasArea) z.areaX!! else z.x, y = if (hasArea) z.areaY!! else z.y,
                width = if (hasArea) z.areaWidth!! else 0f, height = if (hasArea) z.areaHeight!! else 0f,
                labelX = z.labelX ?: z.x, labelY = z.labelY ?: z.y, description = z.description,
            )
        },
        shelfUnits = shelfUnits.map { r ->
            Rect(r.x, r.y, r.width, r.height, r.label,
                r.front?.uppercase()?.let { f -> Side.entries.firstOrNull { it.name == f } })
        },
        walls = walls.map { Wall(it.x1, it.y1, it.x2, it.y2) },
        points = mappedPoints,
        connections = if ("navigation_connection" in missing) emptyList()
            else connections.map { Connection(it.id, it.from, it.to, it.distance) },
        products = products.map { p ->
            Product(
                id = p.id, name = p.name, category = p.category?.takeIf { it.isNotBlank() } ?: UNCATEGORIZED,
                price = p.price, unit = p.unit.orEmpty(), shelfPointId = p.pickupPointId,
                keywords = p.keywords, pairsWith = p.pairsWith, substitutes = p.substitutes,
                // Stock is only trusted when the server sends its deliveries (batches) as well.
                stock = if (batches != null) (p.quantity ?: 0).coerceAtLeast(0) else null,
            )
        },
        batches = batches.orEmpty().mapNotNull { b ->
            require(products.any { it.id == b.productId }) { "Batch ${b.id} has unknown product ${b.productId}" }
            val expiry = b.expiryDate ?: return@mapNotNull null
            ProductBatch("S${b.id}", b.productId, LocalDate.parse(expiry), b.quantity, (b.discountPercent ?: 0).coerceIn(0, 100))
        },
        beacons = mappedBeacons,
    )
}
