package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Store
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Completes a store graph that has aisles but no walkways around them.
 *
 * The store server (2026-11) only connects each row of pickup points to the centre walkway
 * through one point, so every aisle is a dead end: going from one aisle to the next forces the
 * customer back to the centre. Real aisles are open at both ends, so when the store data has no
 * walkway junctions at all, this adds a walkway along the left and right side of the shelf rows
 * (only where there is at least [MIN_CORRIDOR] metres of floor between the shelves and the wall),
 * connected to the end of every row and to the cross aisles in front of and behind the rows.
 *
 * Stores that model their own walkways (any JUNCTION point) are returned unchanged.
 */
object AisleWalkways {
    /** Ids of added points/connections start here, far above the server's ids. */
    const val ID_BASE = 9000
    const val MIN_CORRIDOR = 0.8f

    fun complete(store: Store): Store {
        if (store.connections.isEmpty() || store.points.any { it.type == PointType.JUNCTION }) return store
        val rows = store.points
            .filter { it.type == PointType.SHELF }
            .groupBy { (it.y * 10).roundToInt() }
            .values
            .filter { it.size >= 2 }
            .map { row -> row.sortedBy { it.x } }
            .sortedBy { it.first().y }
        if (rows.size < 2) return store

        // Half the distance between neighbouring pickup points ≈ half a shelf section.
        val gaps = rows.flatMap { row -> row.zipWithNext { a, b -> b.x - a.x } }.filter { it > 0.1f }.sorted()
        val half = (gaps.getOrNull(gaps.size / 2) ?: 1.5f) / 2f
        val leftEdge = rows.minOf { it.first().x } - half
        val rightEdge = rows.maxOf { it.last().x } + half

        val connected = store.connections.flatMap { listOf(it.from, it.to) }.toSet()
        val anchors = store.points.filter { it.type != PointType.SHELF && it.id in connected }
        val backRowY = rows.first().first().y
        val frontRowY = rows.last().first().y
        val back = anchors.filter { it.y < backRowY - 0.3f }.maxByOrNull { it.y }
        val front = anchors.filter { it.y > frontRowY + 0.3f }.minByOrNull { it.y }

        val newPoints = mutableListOf<MapPoint>()
        val newConnections = mutableListOf<Connection>()
        var nextId = maxOf(ID_BASE, (store.points.maxOfOrNull { it.id } ?: 0) + 1)
        var nextConnectionId = maxOf(ID_BASE, (store.connections.maxOfOrNull { it.id } ?: 0) + 1)

        fun connect(a: MapPoint, b: MapPoint) {
            newConnections += Connection(nextConnectionId++, a.id, b.id, hypot(a.x - b.x, a.y - b.y))
        }

        fun addSide(name: String, x: Float, rowEnd: (List<MapPoint>) -> MapPoint) {
            val chain = mutableListOf<Pair<MapPoint, MapPoint?>>() // walkway point → point it joins
            back?.let { chain += MapPoint(nextId++, PointType.JUNCTION, "$name walkway – back", x, it.y, it.zoneId) to it }
            rows.forEachIndexed { i, row ->
                val end = rowEnd(row)
                chain += MapPoint(nextId++, PointType.JUNCTION, "$name walkway – aisle ${i + 1}", x, end.y, end.zoneId) to end
            }
            front?.let { chain += MapPoint(nextId++, PointType.JUNCTION, "$name walkway – front", x, it.y, it.zoneId) to it }
            chain.forEach { (walkway, joins) ->
                newPoints += walkway
                joins?.let { connect(walkway, it) }
            }
            chain.map { it.first }.zipWithNext { a, b -> connect(a, b) }
        }

        if (leftEdge >= MIN_CORRIDOR) addSide("Left", leftEdge / 2f) { it.first() }
        if (store.width - rightEdge >= MIN_CORRIDOR) addSide("Right", (rightEdge + store.width) / 2f) { it.last() }
        if (newPoints.isEmpty()) return store

        return store.copy(points = store.points + newPoints, connections = store.connections + newConnections)
    }
}
