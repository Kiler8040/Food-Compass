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
 * After a pick, [onZoneChange] keeps the dot at the shelf or moves it forward along the leg.
 */
object PositionSnapper {

    /** "Close to the route" threshold in metres. */
    const val SNAP_DISTANCE_METRES = 4f

    /**
     * A confirmed shelf ("Picked"/"Skip") is not given up for a beacon that is at most this far
     * away: pickup rows sit between two beacons, so the neighbouring zone is often detected
     * while the customer is still standing at the shelf.
     */
    const val HOLD_AT_SHELF_METRES = 3f

    data class Snap(val pointId: Int, val snappedToRoute: Boolean)

    /**
     * A new zone was confirmed. Returns where the blue dot goes, or null to keep it where it is.
     *  - zone on the leg being walked → the dot moves forward onto that leg (never further: points
     *    of later legs would skip a stop);
     *  - customer just confirmed a shelf next to that beacon → keep the shelf, it is boundary noise;
     *  - otherwise → beacon point, and the route is recalculated from there.
     */
    fun onZoneChange(
        store: Store,
        currentPointId: Int,
        atConfirmedShelf: Boolean,
        beaconPointId: Int,
        legPath: List<Int>,
        zoneMap: ZoneMap? = null,
    ): Snap? {
        val beacon = store.pointsById[beaconPointId] ?: return null
        val onLeg = snap(store, beaconPointId, legPath, zoneMap = zoneMap)
        if (onLeg.snappedToRoute) return onLeg
        val current = store.pointsById[currentPointId]
        if (atConfirmedShelf && current != null &&
            hypot(current.x - beacon.x, current.y - beacon.y) <= HOLD_AT_SHELF_METRES
        ) return null
        return onLeg
    }

    fun snap(
        store: Store,
        beaconPointId: Int,
        routePath: List<Int>,
        maxDistance: Float = SNAP_DISTANCE_METRES,
        /** With a zone map, a route point also counts when it lies between this beacon and the next one. */
        zoneMap: ZoneMap? = null,
    ): Snap {
        val beacon = store.pointsById[beaconPointId] ?: return Snap(beaconPointId, snappedToRoute = false)
        // Only route points in the beacon's own zone: in a small store the next aisle can be
        // closer than the threshold, and the dot must never jump into an aisle you are not in.
        val zoneId = beacon.zoneId
        val nearest = routePath
            .mapNotNull(store.pointsById::get)
            .filter { zoneId == null || it.zoneId == zoneId || zoneMap?.fits(it.x, it.y, zoneId) == true }
            .minByOrNull { hypot(it.x - beacon.x, it.y - beacon.y) }
            ?: return Snap(beaconPointId, snappedToRoute = false)
        val distance = hypot(nearest.x - beacon.x, nearest.y - beacon.y)
        return if (distance <= maxDistance) Snap(nearest.id, snappedToRoute = true)
        else Snap(beaconPointId, snappedToRoute = false)
    }
}
