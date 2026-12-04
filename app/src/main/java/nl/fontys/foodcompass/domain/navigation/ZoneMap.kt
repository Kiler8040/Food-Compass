package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.Store
import kotlin.math.hypot

/**
 * Which beacon zones a spot on the floor can belong to (pure Kotlin, unit-tested).
 *
 * The zones of the store server are only anchors (one beacon point each), and the pickup rows lie
 * exactly halfway between two beacons (rows at y 9.8 / 7.8 / 5.8 / 3.8, beacons at 10.8 / 8.8 / …).
 * In such a row both neighbouring beacons are about equally strong, so the phone may report
 * either zone. A spot therefore belongs to every zone whose beacon is not clearly further away
 * than the nearest beacon: at most [RATIO] × the nearest distance + [SLACK] metres. RSSI falls
 * with log(distance), so 1.25 × the distance is only about 3 dB weaker – within the noise.
 *
 * Positioning uses this to avoid "corrections" that are really boundary noise: a confirmed zone
 * only moves the dot when the dot is in none of the zones that fit.
 */
class ZoneMap(store: Store) {
    private data class Anchor(val zoneId: String, val x: Float, val y: Float)

    private val anchors: List<Anchor> = store.beacons
        .mapNotNull { b -> store.pointsById[b.pointId]?.let { Anchor(b.zoneId, it.x, it.y) } }
        .distinctBy { it.zoneId }

    /** Zones that fit the spot ([x], [y]); empty when the store has no beacon positions. */
    fun zonesAt(x: Float, y: Float): Set<String> {
        if (anchors.isEmpty()) return emptySet()
        val distances = anchors.map { it.zoneId to hypot(it.x - x, it.y - y) }
        val nearest = distances.minOf { it.second }
        return distances.filter { it.second <= nearest * RATIO + SLACK }.mapTo(LinkedHashSet()) { it.first }
    }

    /** True when the spot can be in [zoneId]. Unknown zones (no beacon position) never block. */
    fun fits(x: Float, y: Float, zoneId: String): Boolean =
        anchors.none { it.zoneId == zoneId } || zoneId in zonesAt(x, y)

    companion object {
        const val RATIO = 1.25f
        const val SLACK = 0.2f

        /**
         * Gives every point without a zone the zone of the beacon it is linked to most closely:
         * shortest walking distance over the store's connections (the server links each pickup
         * row to the beacon of its own zone), straight-line distance for points without connections.
         * Points that already have a zone are kept as they are.
         */
        fun assignZones(store: Store): Store {
            if (store.points.none { it.zoneId == null }) return store
            val beaconPoints = store.beacons.mapNotNull { b -> store.pointsById[b.pointId]?.let { it to b.zoneId } }
            if (beaconPoints.isEmpty()) return store

            // Multi-source Dijkstra from all beacon points (the graphs are tiny: O(n²) is fine).
            val neighbours = HashMap<Int, MutableList<Pair<Int, Float>>>()
            store.connections.forEach { c ->
                neighbours.getOrPut(c.from) { mutableListOf() } += c.to to c.distance
                neighbours.getOrPut(c.to) { mutableListOf() } += c.from to c.distance
            }
            val distance = HashMap<Int, Float>()
            val zone = HashMap<Int, String>()
            beaconPoints.forEach { (p, z) -> distance[p.id] = 0f; zone[p.id] = z }
            val done = HashSet<Int>()
            while (true) {
                // Equal distances: lowest point id first, so a point exactly between two beacons
                // always gets the same zone (same rule as the iOS app).
                val current = distance.filterKeys { it !in done }.entries
                    .minWithOrNull(compareBy<Map.Entry<Int, Float>>({ it.value }, { it.key })) ?: break
                done += current.key
                neighbours[current.key].orEmpty().forEach { (next, length) ->
                    val d = current.value + length
                    val old = distance[next]
                    if (old == null || d < old - TIE_METRES) {
                        distance[next] = d
                        zone[next] = zone.getValue(current.key)
                    }
                }
            }

            fun straightLineZone(x: Float, y: Float): String =
                beaconPoints.minBy { (p, _) -> hypot(p.x - x, p.y - y) }.second

            return store.copy(points = store.points.map { p ->
                if (p.zoneId != null) p else p.copy(zoneId = zone[p.id] ?: straightLineZone(p.x, p.y))
            })
        }

        private const val TIE_METRES = 0.01f
    }
}
