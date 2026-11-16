package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.Store
import kotlin.math.hypot

/**
 * Positioning rule, first version (design document, section 3.3):
 *  - the phone only knows the strongest beacon (= its zone);
 *  - if that beacon's point is close to the current route (same zone) → snap the blue dot to
 *    the nearest point ON the route (the route stays the same);
 *  - otherwise → snap the blue dot to the beacon point and recalculate the route from there.
 * No free or interpolated coordinates: the dot is always on a stored point.
 * (Smooth sliding / trilateration are deliberately out of v1.)
 */
object PositionSnapper {

    /** "Close to the route" threshold in metres. */
    const val SNAP_DISTANCE_METRES = 4f

    data class Snap(val pointId: Int, val snappedToRoute: Boolean)

    fun snap(
        store: Store,
        beaconPointId: Int,
        routePath: List<Int>,
        maxDistance: Float = SNAP_DISTANCE_METRES,
    ): Snap {
        val beacon = store.pointsById[beaconPointId] ?: return Snap(beaconPointId, snappedToRoute = false)
        // Only route points in the beacon's own zone: in a small store the next aisle can be
        // closer than the threshold, and the dot must never jump into an aisle you are not in.
        val nearest = routePath
            .mapNotNull(store.pointsById::get)
            .filter { beacon.zoneId == null || it.zoneId == beacon.zoneId }
            .minByOrNull { hypot(it.x - beacon.x, it.y - beacon.y) }
            ?: return Snap(beaconPointId, snappedToRoute = false)
        val distance = hypot(nearest.x - beacon.x, nearest.y - beacon.y)
        return if (distance <= maxDistance) Snap(nearest.id, snappedToRoute = true)
        else Snap(beaconPointId, snappedToRoute = false)
    }
}
