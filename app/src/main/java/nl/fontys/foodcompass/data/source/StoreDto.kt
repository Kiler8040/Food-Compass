package nl.fontys.foodcompass.data.source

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
import nl.fontys.foodcompass.data.model.Wall
import nl.fontys.foodcompass.data.model.Zone
import java.time.LocalDate

/*
 * Wire format of a store. The same JSON shape is used for the bundled demo file and is the
 * proposed response of the store server (GET /stores/{id}) that the Network & Cloud team builds.
 */

@Serializable
data class StoreFileDto(
    val store: StoreInfoDto,
    val zones: List<ZoneDto>,
    val walls: List<WallDto> = emptyList(),
    val shelfUnits: List<RectDto> = emptyList(),
    val points: List<PointDto>,
    val connections: List<ConnectionDto>,
    val products: List<ProductDto>,
    val batches: List<BatchDto>,
    val beacons: List<BeaconDto>,
)

@Serializable
data class StoreInfoDto(
    val id: Int,
    val name: String,
    val address: String = "",
    val imagePath: String? = null,
    val width: Float,
    val height: Float,
    val entrancePointId: Int,
    val checkoutPointId: Int,
    val beaconMajor: Int,
)

@Serializable
data class ZoneDto(
    val id: String,
    val name: String,
    val color: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val labelX: Float? = null,
    val labelY: Float? = null,
)

@Serializable
data class RectDto(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val label: String? = null,
    /** "N", "E", "S" or "W": the side customers pick from. */
    val front: String? = null,
)

@Serializable
data class WallDto(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

@Serializable
data class PointDto(
    val id: Int,
    val type: String,
    val name: String,
    val x: Float,
    val y: Float,
    val zoneId: String? = null,
)

@Serializable
data class ConnectionDto(val id: Int, val from: Int, val to: Int, val distance: Float)

@Serializable
data class ProductDto(
    val id: Int,
    val name: String,
    val category: String,
    val price: Double,
    val unit: String,
    val shelfPointId: Int,
    val keywords: List<String> = emptyList(),
    val pairsWith: List<Int> = emptyList(),
    val substitutes: List<Int> = emptyList(),
)

/**
 * A real server sends [expiryDate] (ISO yyyy-MM-dd). The demo file uses [expiresInDays]
 * relative to today so the near-expiry deals never go stale.
 */
@Serializable
data class BatchDto(
    val id: String,
    val productId: Int,
    val expiryDate: String? = null,
    val expiresInDays: Int? = null,
    val quantity: Int,
    val discountPercent: Int = 0,
)

@Serializable
data class BeaconDto(
    val id: Int,
    val uuid: String,
    val major: Int,
    val minor: Int,
    val zoneId: String,
    val pointId: Int,
)

fun StoreFileDto.toDomain(today: LocalDate = LocalDate.now()): Store = Store(
    id = store.id,
    name = store.name,
    address = store.address,
    imagePath = store.imagePath,
    width = store.width,
    height = store.height,
    entrancePointId = store.entrancePointId,
    checkoutPointId = store.checkoutPointId,
    beaconMajor = store.beaconMajor,
    zones = zones.map { Zone(it.id, it.name, parseColor(it.color), it.x, it.y, it.width, it.height, it.labelX, it.labelY) },
    shelfUnits = shelfUnits.map { Rect(it.x, it.y, it.width, it.height, it.label, it.front?.let(Side::valueOf)) },
    walls = walls.map { Wall(it.x1, it.y1, it.x2, it.y2) },
    points = points.map { MapPoint(it.id, PointType.valueOf(it.type), it.name, it.x, it.y, it.zoneId) },
    connections = connections.map { Connection(it.id, it.from, it.to, it.distance) },
    products = products.map {
        Product(
            it.id, it.name, it.category, it.price, it.unit, it.shelfPointId,
            it.keywords, it.pairsWith, it.substitutes,
        )
    },
    batches = batches.map {
        val date = it.expiryDate?.let(LocalDate::parse)
            ?: today.plusDays((it.expiresInDays ?: 0).toLong())
        ProductBatch(it.id, it.productId, date, it.quantity, it.discountPercent)
    },
    beacons = beacons.map { Beacon(it.id, it.uuid, it.major, it.minor, it.zoneId, it.pointId) },
)

/** "#RRGGBB" or "#AARRGGBB" → ARGB long. */
internal fun parseColor(hex: String): Long {
    val clean = hex.removePrefix("#")
    val value = clean.toLong(16)
    return if (clean.length == 6) 0xFF000000 or value else value
}
