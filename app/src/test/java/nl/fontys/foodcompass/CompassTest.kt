package nl.fontys.foodcompass

import nl.fontys.foodcompass.positioning.Compass
import nl.fontys.foodcompass.positioning.CompassCalibration
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class CompassTest {
    private val eps = 1e-3f

    @Test
    fun `flat phone pointing east has azimuth 90 degrees`() {
        // Phone axes in world coordinates: top edge (y) points east, x points south, screen up.
        val r = floatArrayOf(
            0f, 1f, 0f,
            -1f, 0f, 0f,
            0f, 0f, 1f,
        )
        assertEquals((PI / 2).toFloat(), Compass.azimuthOf(r), eps)
    }

    @Test
    fun `upright phone uses the direction of the camera`() {
        // Top edge points up, screen faces south, so the camera (−z) looks north.
        val r = floatArrayOf(
            1f, 0f, 0f,
            0f, 0f, -1f,
            0f, 1f, 0f,
        )
        assertEquals(0f, Compass.azimuthOf(r), eps)
    }

    @Test
    fun `calibration maps the phone direction onto the map`() {
        // While facing map direction "towards the back" (−90°) the phone pointed north-east (45°).
        val offset = CompassCalibration.normalize((-PI / 2).toFloat() - (PI / 4).toFloat())
        assertEquals((-PI / 2).toFloat(), CompassCalibration.mapHeading((PI / 4).toFloat(), offset), eps)
        // Turning 90° clockwise in the store also turns 90° clockwise on the map (towards the right).
        assertEquals(0f, CompassCalibration.mapHeading((3 * PI / 4).toFloat(), offset), eps)
    }
}
