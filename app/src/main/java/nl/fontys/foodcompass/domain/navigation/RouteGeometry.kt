package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.MapPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Turn types shown in the live navigation banner (relative to the walking direction). */
enum class ManeuverType {
    DEPART, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, U_TURN, ARRIVE;

    val isLeft: Boolean get() = this == SLIGHT_LEFT || this == LEFT || this == SHARP_LEFT
    val isRight: Boolean get() = this == SLIGHT_RIGHT || this == RIGHT || this == SHARP_RIGHT
}

/** Side of the walking direction on which a shelf (or other target) lies. */
enum class TargetSide(val phrase: String) { LEFT("on your left"), RIGHT("on your right"), AHEAD("ahead of you") }

/**
 * One instruction of a walking leg.
 * @param atMetres distance along the leg where the manoeuvre happens
 * @param metresAfter straight distance walked after it (until the next manoeuvre)
 */
data class Maneuver(
    val type: ManeuverType,
    val atMetres: Float,
    val x: Float,
    val y: Float,
    val metresAfter: Float,
    /** Zone the customer walks into after this manoeuvre, if it changes. */
    val towardsZoneId: String?,
)

/**
 * A walking path as a polyline in store metres (x to the right, y towards the entrance/front).
 * Used to place the customer continuously on the route and to derive turn-by-turn instructions
 * relative to the walking direction ("turn left"), as in car navigation.
 */
class RoutePolyline(val points: List<MapPoint>) {

    private val cumulative: FloatArray = FloatArray(points.size).also { acc ->
        for (i in 1 until points.size) {
            acc[i] = acc[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
    }

    val length: Float get() = cumulative.lastOrNull() ?: 0f

    /** Position at [distance] metres from the start (clamped to the path). */
    fun pointAt(distance: Float): Pair<Float, Float> {
        if (points.isEmpty()) return 0f to 0f
        if (points.size == 1 || distance <= 0f) return points.first().x to points.first().y
        if (distance >= length) return points.last().x to points.last().y
        val i = segmentIndex(distance)
        val a = points[i]
        val b = points[i + 1]
        val segment = cumulative[i + 1] - cumulative[i]
        val t = if (segment <= 0f) 0f else (distance - cumulative[i]) / segment
        return (a.x + (b.x - a.x) * t) to (a.y + (b.y - a.y) * t)
    }

    /** Walking direction at [distance] in radians (atan2 of dy, dx), or null for a zero-length path. */
    fun headingAt(distance: Float): Float? {
        if (length <= 0f) return null
        val d = distance.coerceIn(0f, length - 0.001f)
        var i = segmentIndex(d)
        // Skip zero-length segments (duplicated points).
        while (i < points.size - 2 && cumulative[i + 1] - cumulative[i] < 0.001f) i++
        val a = points[i]
        val b = points[i + 1]
        return atan2(b.y - a.y, b.x - a.x)
    }

    /** The part of the path still ahead of someone at [distance], starting at their position. */
    fun remainingPoints(distance: Float): List<Pair<Float, Float>> {
        if (points.isEmpty()) return emptyList()
        val result = mutableListOf(pointAt(distance))
        for (i in points.indices) {
            if (cumulative[i] > distance + 0.001f) result += points[i].x to points[i].y
        }
        return result
    }

    /**
     * Closest place on the path to ([x], [y]): distance along the path from the start, and how far
     * the given point is from the path (metres).
     */
    fun project(x: Float, y: Float): Pair<Float, Float> {
        if (points.isEmpty()) return 0f to Float.POSITIVE_INFINITY
        if (points.size == 1) return 0f to hypot(x - points[0].x, y - points[0].y)
        var bestAlong = 0f
        var bestDistance = Float.POSITIVE_INFINITY
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 0f) 0f else (((x - a.x) * dx + (y - a.y) * dy) / len2).coerceIn(0f, 1f)
            val distance = hypot(x - (a.x + dx * t), y - (a.y + dy * t))
            if (distance < bestDistance - 0.001f) {
                bestDistance = distance
                bestAlong = cumulative[i] + (cumulative[i + 1] - cumulative[i]) * t
            }
        }
        return bestAlong to bestDistance
    }

    /** Index of the point at which the walker is (or the last passed one). */
    fun passedPointIndex(distance: Float): Int = if (points.size < 2) 0 else segmentIndex(distance)

    private fun segmentIndex(distance: Float): Int {
        var i = 0
        while (i < points.size - 2 && cumulative[i + 1] <= distance) i++
        return i
    }

    /**
     * Turn-by-turn instructions: DEPART, then one entry per real change of direction
     * (collinear points are merged), then ARRIVE at the end.
     */
    fun maneuvers(): List<Maneuver> {
        val corners = mutableListOf<Int>() // indices of points where the direction changes
        val clean = points.indices.filter { i -> i == 0 || distanceBetween(points[i - 1], points[i]) > 0.01f }
        if (clean.size < 2) {
            val p = points.firstOrNull() ?: return emptyList()
            return listOf(Maneuver(ManeuverType.ARRIVE, 0f, p.x, p.y, 0f, null))
        }
        for (k in 1 until clean.size - 1) {
            val a = points[clean[k - 1]]
            val b = points[clean[k]]
            val c = points[clean[k + 1]]
            if (abs(turnAngle(a, b, c)) >= STRAIGHT_LIMIT) corners += clean[k]
        }
        val result = mutableListOf<Maneuver>()
        val first = points[clean[0]]
        val firstEnd = corners.firstOrNull() ?: clean.last()
        result += Maneuver(
            ManeuverType.DEPART, 0f, first.x, first.y,
            metresAfter = cumulative[firstEnd],
            towardsZoneId = points[firstEnd].zoneId.takeIf { it != first.zoneId },
        )
        corners.forEachIndexed { n, index ->
            val k = clean.indexOf(index)
            val angle = turnAngle(points[clean[k - 1]], points[index], points[clean[k + 1]])
            val nextIndex = corners.getOrNull(n + 1) ?: clean.last()
            result += Maneuver(
                type = classify(angle),
                atMetres = cumulative[index],
                x = points[index].x,
                y = points[index].y,
                metresAfter = cumulative[nextIndex] - cumulative[index],
                towardsZoneId = points[nextIndex].zoneId.takeIf { it != points[index].zoneId },
            )
        }
        val last = points[clean.last()]
        result += Maneuver(ManeuverType.ARRIVE, length, last.x, last.y, 0f, null)
        return result
    }

    companion object {
        /** Direction changes below this many degrees count as "keep straight". */
        const val STRAIGHT_LIMIT = 25f

        private fun distanceBetween(a: MapPoint, b: MapPoint) = hypot(b.x - a.x, b.y - a.y)

        /**
         * Signed turn at b in degrees, positive = right turn. The y axis points to the front of
         * the store (down on the map), so a positive cross product is a clockwise = right turn.
         */
        fun turnAngle(a: MapPoint, b: MapPoint, c: MapPoint): Float {
            val h1 = atan2(b.y - a.y, b.x - a.x)
            val h2 = atan2(c.y - b.y, c.x - b.x)
            return Math.toDegrees(normalize(h2 - h1).toDouble()).toFloat()
        }

        fun classify(degrees: Float): ManeuverType {
            val a = abs(degrees)
            return when {
                a < STRAIGHT_LIMIT -> ManeuverType.STRAIGHT
                a > 160f -> ManeuverType.U_TURN
                degrees > 0 -> when {
                    a < 60f -> ManeuverType.SLIGHT_RIGHT
                    a <= 120f -> ManeuverType.RIGHT
                    else -> ManeuverType.SHARP_RIGHT
                }
                else -> when {
                    a < 60f -> ManeuverType.SLIGHT_LEFT
                    a <= 120f -> ManeuverType.LEFT
                    else -> ManeuverType.SHARP_LEFT
                }
            }
        }

        /** Angle in (-PI, PI]. */
        fun normalize(radians: Float): Float {
            var a = radians
            while (a <= -PI) a += (2 * PI).toFloat()
            while (a > PI) a -= (2 * PI).toFloat()
            return a
        }

        /**
         * Which side of someone walking in direction [heading] the point ([tx], [ty]) is on,
         * seen from ([x], [y]).
         */
        fun sideOf(x: Float, y: Float, heading: Float, tx: Float, ty: Float): TargetSide {
            val dx = tx - x
            val dy = ty - y
            if (hypot(dx, dy) < 0.01f) return TargetSide.AHEAD
            val relative = normalize(atan2(dy, dx) - heading)
            val degrees = Math.toDegrees(relative.toDouble())
            return when {
                abs(degrees) < 35.0 -> TargetSide.AHEAD
                degrees > 0 -> TargetSide.RIGHT
                else -> TargetSide.LEFT
            }
        }

        /** Unit vector of a heading, for callers that work in x/y. */
        fun direction(heading: Float): Pair<Float, Float> = cos(heading) to sin(heading)
    }
}

/** Spoken / banner text of a manoeuvre, e.g. "Turn left" or "Head towards Fresh Produce". */
fun Maneuver.instruction(zoneName: String?): String {
    val towards = zoneName?.let { " towards $it" } ?: ""
    return when (type) {
        ManeuverType.DEPART -> "Head straight$towards"
        ManeuverType.STRAIGHT -> "Continue straight$towards"
        ManeuverType.SLIGHT_LEFT -> "Keep left$towards"
        ManeuverType.LEFT -> "Turn left$towards"
        ManeuverType.SHARP_LEFT -> "Turn sharp left$towards"
        ManeuverType.SLIGHT_RIGHT -> "Keep right$towards"
        ManeuverType.RIGHT -> "Turn right$towards"
        ManeuverType.SHARP_RIGHT -> "Turn sharp right$towards"
        ManeuverType.U_TURN -> "Turn around$towards"
        ManeuverType.ARRIVE -> "Arrive"
    }
}

/** "3 m" for the banner; below half a metre the manoeuvre is "now". */
fun walkingDistanceLabel(metres: Float): String = when {
    metres < 0.5f -> "Now"
    metres < 10f -> "${(metres * 2).roundToInt() / 2f}".removeSuffix(".0") + " m"
    else -> "${metres.roundToInt()} m"
}
