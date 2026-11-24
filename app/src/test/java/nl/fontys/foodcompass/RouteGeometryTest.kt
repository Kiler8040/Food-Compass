package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.domain.navigation.ManeuverType
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import nl.fontys.foodcompass.domain.navigation.TargetSide
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class RouteGeometryTest {

    private fun pt(id: Int, x: Float, y: Float, zone: String = "Z1") = MapPoint(id, PointType.JUNCTION, "P$id", x, y, zone)

    @Test
    fun `walking to the back then right is a right turn`() {
        // y grows towards the front, so walking "up" the map is towards the back
        val path = RoutePolyline(listOf(pt(1, 4f, 10f), pt(2, 4f, 6f), pt(3, 7f, 6f, "Z2")))
        val m = path.maneuvers()
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.RIGHT, ManeuverType.ARRIVE), m.map { it.type })
        assertEquals(4f, m[1].atMetres, 0.001f)
        assertEquals(3f, m[1].metresAfter, 0.001f)
        assertEquals("Z2", m[1].towardsZoneId)
        assertEquals(7f, path.length, 0.001f)
    }

    @Test
    fun `left turn and collinear points are merged`() {
        val path = RoutePolyline(listOf(pt(1, 4f, 10f), pt(2, 4f, 8f), pt(3, 4f, 6f), pt(4, 1f, 6f)))
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.LEFT, ManeuverType.ARRIVE), path.maneuvers().map { it.type })
    }

    @Test
    fun `position and heading along the path`() {
        val path = RoutePolyline(listOf(pt(1, 0f, 0f), pt(2, 2f, 0f), pt(3, 2f, 2f)))
        val (x, y) = path.pointAt(3f)
        assertEquals(2f, x, 0.001f)
        assertEquals(1f, y, 0.001f)
        assertEquals((PI / 2).toFloat(), path.headingAt(3f)!!, 0.001f)
        assertEquals(listOf(2f to 1f, 2f to 2f), path.remainingPoints(3f))
    }

    @Test
    fun `shelf side relative to walking direction`() {
        val up = (-PI / 2).toFloat() // towards the back of the store
        assertEquals(TargetSide.RIGHT, RoutePolyline.sideOf(4f, 6f, up, 5f, 6f))
        assertEquals(TargetSide.LEFT, RoutePolyline.sideOf(4f, 6f, up, 3f, 6.2f))
        assertEquals(TargetSide.AHEAD, RoutePolyline.sideOf(4f, 6f, up, 4f, 4f))
    }

    @Test
    fun `single point leg only arrives`() {
        assertEquals(listOf(ManeuverType.ARRIVE), RoutePolyline(listOf(pt(1, 1f, 1f))).maneuvers().map { it.type })
    }
}
