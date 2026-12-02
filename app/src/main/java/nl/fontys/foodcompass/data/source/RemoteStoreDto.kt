package nl.fontys.foodcompass.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ProductBatch
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import java.time.LocalDate

/** Wire format of GET /api/stores/{id}/data, separate from the bundled demo format. */
@Serializable
data class RemoteStoreDto(
    val store: RemoteStoreInfoDto,
    val zones: List<RemoteZoneDto>,
    val beacons: List<RemoteBeaconDto>,
    val products: List<RemoteProductDto>,
    @SerialName("navigation_points") val points: List<RemotePointDto>,
    @SerialName("navigation_connections") val connections: List<RemoteConnectionDto> = emptyList(),
    /** Optional: near-expiry stock. Without it the app shows its own sample offers (SampleDeals). */
    val batches: List<RemoteBatchDto> = emptyList(),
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
)

/**
 * Proposed contract for the server team (one row per delivery of a product), e.g.
 * {"batch_id": 7, "product_id": 1, "expiry_date": "2026-11-30", "quantity": 6, "discount_percent": 35}
 */
@Serializable
data class RemoteBatchDto(
    @SerialName("batch_id") val id: Int,
    @SerialName("product_id") val productId: Int,
    @SerialName("expiry_date") val expiryDate: String,
    val quantity: Int,
    @SerialName("discount_percent") val discountPercent: Int = 0,
)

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
        // Only a zone anchor is known; do not invent coverage rectangles.
        zones = zones.map { Zone(it.id.toString(), it.name, 0xFF64748BL,
            it.x, it.y, 0f, 0f, it.x, it.y) },
        shelfUnits = emptyList(), walls = emptyList(), points = mappedPoints,
        connections = if ("navigation_connection" in missing) emptyList()
            else connections.map { Connection(it.id, it.from, it.to, it.distance) },
        products = products.map { p ->
            Product(p.id, p.name, p.category ?: "Uncategorized", p.price,
                p.unit.orEmpty(), p.pickupPointId, emptyList(), emptyList())
        },
        batches = batches.map { b ->
            require(products.any { it.id == b.productId }) { "Batch ${b.id} has unknown product ${b.productId}" }
            ProductBatch("S${b.id}", b.productId, LocalDate.parse(b.expiryDate), b.quantity, b.discountPercent.coerceIn(0, 100))
        },
        beacons = mappedBeacons,
    )
}
