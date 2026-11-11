package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.MapPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Turns a list of points into a short instruction such as
 * "Walk 9 m towards the back, then 6 m to the right".
 * Directions are relative to the map (top of the map = back wall of the store), which is shown
 * on the same screen.
 *
 * TODO(smart industry): once the phone heading (compass sensor) is used, convert these into
 *  "turn left / turn right" relative to the walking direction.
 */
object DirectionsBuilder {

    enum class Heading(val phrase: String) {
        BACK("towards the back"),
        FRONT("towards the front"),
        LEFT("to the left"),
        RIGHT("to the right"),
    }

    data class Leg(val heading: Heading, val metres: Float)

    fun legs(path: List<MapPoint>): List<Leg> {
        val legs = mutableListOf<Leg>()
        for ((a, b) in path.zipWithNext()) {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val length = hypot(dx, dy)
            if (length < 0.01f) continue
            val heading = if (abs(dx) >= abs(dy)) {
                if (dx > 0) Heading.RIGHT else Heading.LEFT
            } else {
                if (dy < 0) Heading.BACK else Heading.FRONT
            }
            val last = legs.lastOrNull()
            if (last != null && last.heading == heading) {
                legs[legs.lastIndex] = last.copy(metres = last.metres + length)
            } else {
                legs += Leg(heading, length)
            }
        }
        return legs
    }

    fun describe(path: List<MapPoint>): String {
        val legs = legs(path)
        if (legs.isEmpty()) return "You are already here."
        val parts = legs.map { "${it.metres.roundToInt().coerceAtLeast(1)} m ${it.heading.phrase}" }
        return "Walk " + when (parts.size) {
            1 -> parts[0]
            else -> parts.dropLast(1).joinToString(", ") + ", then " + parts.last()
        }
    }
}
