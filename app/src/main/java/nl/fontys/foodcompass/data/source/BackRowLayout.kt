package nl.fontys.foodcompass.data.source

import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.Store
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Fifth shelf row in Zone B5 (back of the store, next to the exit).
 *
 * The server store (2026-11-24) has five beacon zones but shelves in only four of them, and no
 * product categories at all. The categories of the team's store design that have no product on
 * the server – Drinks, Fish and Frozen – are placed here, in the same pattern as the other rows:
 * four pickup points 1.5 m apart, 1 m in front of the zone's beacon, linked to the centre walkway
 * at x = 4.8. Frozen food sits closest to the exit so it stays cold.
 *
 * The same ids are proposed for the database (tools/back_row_zone_b5.sql). As soon as the server
 * has shelves in this row, or products with these names, the server data is used unchanged.
 */
object BackRowLayout {
    const val ROW_Y = 1.8f

    private data class Pickup(val id: Int, val x: Float)
    private data class NewProduct(
        val id: Int, val name: String, val category: String, val price: Double,
        val unit: String, val pickupId: Int, val keywords: List<String>,
    )

    private val pickups = listOf(Pickup(26, 6.3f), Pickup(27, 4.8f), Pickup(28, 3.3f), Pickup(29, 1.8f))

    private val products = listOf(
        NewProduct(35, "Mineral water", "Drinks", 0.69, "1.5 l", 29, listOf("water", "mineral water")),
        NewProduct(36, "Orange juice", "Drinks", 2.39, "1 l", 29, listOf("orange juice", "juice")),
        NewProduct(37, "Cola", "Drinks", 1.79, "1.5 l", 29, listOf("cola", "soda")),
        NewProduct(38, "Salmon fillet", "Fish", 7.49, "250 g", 26, listOf("salmon", "salmon fillet", "fish")),
        NewProduct(39, "Frozen pizza", "Frozen", 3.29, "1 pc", 27, listOf("pizza", "frozen pizza")),
        NewProduct(40, "Frozen peas", "Frozen", 1.59, "750 g", 27, listOf("peas", "frozen peas")),
        NewProduct(41, "Vanilla ice cream", "Frozen", 3.99, "1 l", 28, listOf("ice cream", "vanilla ice cream")),
        NewProduct(42, "Frozen berries", "Frozen", 3.49, "500 g", 28, listOf("berries", "frozen berries", "blueberries")),
    )

    fun extend(store: Store): Store {
        if (store.id != 1 || store.name != "Demo Store" || store.connections.isEmpty()) return store
        val shelves = store.points.filter { it.type == PointType.SHELF }
        // Only the known server layout: four full rows, nothing behind the last one yet.
        val rows = shelves.groupBy { it.y }.keys
        if (rows.size != 4 || listOf(3.8f, 5.8f, 7.8f, 9.8f).any { y -> rows.none { abs(it - y) < 0.01f } }) return store
        if (shelves.any { it.y < 3.3f }) return store
        if (pickups.any { it.id in store.pointsById }) return store
        val names = store.products.map { it.name.lowercase() }.toSet()
        if (products.any { it.name.lowercase() in names || it.id in store.productsById }) return store

        // The zone's beacon point (Zone B5, at x 4.5 / y 2.8 on the server) joins the row to the centre walkway.
        val beaconPoint = store.beacons.mapNotNull { store.pointsById[it.pointId] }
            .filter { it.y < 3.3f && it.y > ROW_Y }
            .minByOrNull { abs(it.x - store.width / 2f) } ?: return store
        val zoneId = beaconPoint.zoneId

        val points = pickups.map { MapPoint(it.id, PointType.SHELF, "Pickup point ${it.id}", it.x, ROW_Y, zoneId) }
        val byId = points.associateBy { it.id }
        val centre = points.minBy { abs(it.x - 4.8f) }
        var connectionId = (store.connections.maxOfOrNull { it.id } ?: 0) + 1
        fun link(a: MapPoint, b: MapPoint) = Connection(connectionId++, a.id, b.id, hypot(a.x - b.x, a.y - b.y))
        val connections = listOf(link(beaconPoint, centre)) + points.zipWithNext { a, b -> link(a, b) }

        return store.copy(
            points = store.points + points,
            connections = store.connections + connections,
            products = store.products + products.map { p ->
                Product(p.id, p.name, p.category, p.price, p.unit, byId.getValue(p.pickupId).id, p.keywords, emptyList())
            },
        )
    }
}
