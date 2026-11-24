package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Virtual camera in store metres: x to the right, y towards the front of the store (as on the
 * 2D map), z up. [yaw] is the looking direction on the floor (atan2(dy, dx)), [pitch] how far
 * the camera looks down (0 = horizon, PI/2 = straight down).
 */
data class CameraPose(
    val x: Float,
    val y: Float,
    val z: Float,
    val yaw: Float,
    val pitch: Float,
    val fovDegrees: Float,
) {
    fun lerp(to: CameraPose, t: Float) = CameraPose(
        x = x + (to.x - x) * t,
        y = y + (to.y - y) * t,
        z = z + (to.z - z) * t,
        yaw = yaw + angleDelta(yaw, to.yaw) * t,
        pitch = pitch + (to.pitch - pitch) * t,
        fovDegrees = fovDegrees + (to.fovDegrees - fovDegrees) * t,
    )
}

/** Shortest signed difference between two angles. */
fun angleDelta(from: Float, to: Float): Float {
    var d = to - from
    while (d > PI) d -= (2 * PI).toFloat()
    while (d < -PI) d += (2 * PI).toFloat()
    return d
}

/** A point in camera space: [x] right, [y] up, [z] depth (forward). */
class CamPoint(val x: Float, val y: Float, val z: Float)

/** Perspective projection with near-plane clipping, enough for a small store drawn on a Canvas. */
class Projector(pose: CameraPose, val width: Float, val height: Float, horizonFraction: Float = 0.5f) {
    private val rx = -sin(pose.yaw)
    private val ry = cos(pose.yaw)
    private val fx = cos(pose.pitch) * cos(pose.yaw)
    private val fy = cos(pose.pitch) * sin(pose.yaw)
    private val fz = -sin(pose.pitch)
    private val ux = sin(pose.pitch) * cos(pose.yaw)
    private val uy = sin(pose.pitch) * sin(pose.yaw)
    private val uz = cos(pose.pitch)
    private val cx = pose.x
    private val cy = pose.y
    private val cz = pose.z
    private val centerX = width / 2f
    private val centerY = height * horizonFraction

    /** Pixels per metre at depth 1 m. */
    val focal: Float = (width / 2f) / tan(Math.toRadians(pose.fovDegrees / 2.0).toFloat())

    fun toCamera(x: Float, y: Float, z: Float): CamPoint {
        val dx = x - cx
        val dy = y - cy
        val dz = z - cz
        return CamPoint(
            x = dx * rx + dy * ry,
            y = dx * ux + dy * uy + dz * uz,
            z = dx * fx + dy * fy + dz * fz,
        )
    }

    fun screen(c: CamPoint): Offset = Offset(centerX + focal * c.x / c.z, centerY - focal * c.y / c.z)

    /** Screen position of a world point, or null if it is behind the camera. */
    fun project(x: Float, y: Float, z: Float): Offset? {
        val c = toCamera(x, y, z)
        return if (c.z < NEAR) null else screen(c)
    }

    fun depth(x: Float, y: Float, z: Float): Float = toCamera(x, y, z).z

    /** Pixels per metre for something at this depth. */
    fun scaleAt(depth: Float): Float = focal / depth.coerceAtLeast(NEAR)

    /** Polygon given as x,y,z triples; clipped against the near plane. Null when fully hidden. */
    fun polygon(xyz: FloatArray): Path? {
        val n = xyz.size / 3
        if (n < 3) return null
        val input = ArrayList<CamPoint>(n)
        for (i in 0 until n) input += toCamera(xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2])
        val clipped = clipNear(input)
        if (clipped.size < 3) return null
        val path = Path()
        clipped.forEachIndexed { i, c ->
            val s = screen(c)
            if (!s.x.isFinite() || !s.y.isFinite()) return null
            if (i == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y)
        }
        path.close()
        return path
    }

    /** Floor rectangle (z = [z]). */
    fun floorRect(x0: Float, y0: Float, x1: Float, y1: Float, z: Float = 0f): Path? =
        polygon(floatArrayOf(x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z))

    /** Line segment clipped against the near plane. */
    fun segment(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float): Pair<Offset, Offset>? {
        var a = toCamera(x1, y1, z1)
        var b = toCamera(x2, y2, z2)
        if (a.z < NEAR && b.z < NEAR) return null
        if (a.z < NEAR) a = intersect(b, a)
        if (b.z < NEAR) b = intersect(a, b)
        return screen(a) to screen(b)
    }

    private fun clipNear(input: List<CamPoint>): List<CamPoint> {
        if (input.all { it.z >= NEAR }) return input
        val output = ArrayList<CamPoint>(input.size + 2)
        for (i in input.indices) {
            val current = input[i]
            val previous = input[(i + input.size - 1) % input.size]
            val currentIn = current.z >= NEAR
            val previousIn = previous.z >= NEAR
            if (currentIn) {
                if (!previousIn) output += intersect(current, previous)
                output += current
            } else if (previousIn) {
                output += intersect(previous, current)
            }
        }
        return output
    }

    /** Point on the segment inside → outside where it crosses the near plane. */
    private fun intersect(inside: CamPoint, outside: CamPoint): CamPoint {
        val t = (inside.z - NEAR) / (inside.z - outside.z)
        return CamPoint(
            inside.x + (outside.x - inside.x) * t,
            inside.y + (outside.y - inside.y) * t,
            NEAR,
        )
    }

    companion object {
        const val NEAR = 0.08f
    }
}
