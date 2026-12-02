package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import nl.fontys.foodcompass.domain.navigation.StepProgress
import nl.fontys.foodcompass.positioning.BeaconPass
import nl.fontys.foodcompass.positioning.BeaconProximity
import nl.fontys.foodcompass.positioning.BeaconReading
import nl.fontys.foodcompass.positioning.StepDetectionAlgorithm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class StepTrackingTest {

    private fun p(id: Int, x: Float, y: Float) = MapPoint(id, PointType.JUNCTION, "P$id", x, y, null)

    /** 4 m to the right (heading 0), then 3 m "down" the map (heading +90°). */
    private val leg = RoutePolyline(listOf(p(1, 0f, 0f), p(2, 4f, 0f), p(3, 4f, 3f)))
    private val east = 0f
    private val south = (PI / 2).toFloat()
    private val west = PI.toFloat()

    // --- RoutePolyline.project -----------------------------------------------------------------

    @Test
    fun `project finds the distance along the path and the offset`() {
        val (along, offset) = leg.project(2f, 0.5f)
        assertEquals(2f, along, 0.001f)
        assertEquals(0.5f, offset, 0.001f)
        val (along2, offset2) = leg.project(4.3f, 2f)
        assertEquals(6f, along2, 0.001f)
        assertEquals(0.3f, offset2, 0.001f)
    }

    // --- StepProgress ---------------------------------------------------------------------------

    @Test
    fun `steps along the route move the dot forward, standing still does not`() {
        val tracker = StepProgress()
        var progress = 0f
        repeat(4) { progress = tracker.onStep(progress, leg, east) }
        assertEquals(4 * StepProgress.DEFAULT_STEP_METRES, progress, 0.001f)
    }

    @Test
    fun `walking back moves back and walking sideways does not move`() {
        val tracker = StepProgress()
        var progress = 2f
        progress = tracker.onStep(progress, leg, west)
        assertEquals(2f - StepProgress.DEFAULT_STEP_METRES, progress, 0.001f)
        progress = tracker.onStep(progress, leg, (-PI / 2).toFloat()) // facing the shelf on the left
        assertEquals(2f - StepProgress.DEFAULT_STEP_METRES, progress, 0.001f)
    }

    @Test
    fun `turning into the next aisle a little early keeps moving`() {
        val tracker = StepProgress()
        // 0.5 m before the corner, already facing the new direction
        assertTrue(tracker.onStep(3.5f, leg, south) > 3.5f)
    }

    @Test
    fun `the dot stays on the route and never runs past the end`() {
        val tracker = StepProgress()
        var progress = 6.8f
        repeat(5) { progress = tracker.onStep(progress, leg, south) }
        assertEquals(leg.length, progress, 0.001f)
    }

    @Test
    fun `without a compass every step counts forward`() {
        assertEquals(StepProgress.DEFAULT_STEP_METRES, StepProgress().onStep(0f, leg, null), 0.001f)
    }

    @Test
    fun `beacon fix corrects the drift and ignores beacons far from the route`() {
        val tracker = StepProgress()
        assertEquals(2f, tracker.onFix(leg, 2f, 0.6f)!!, 0.001f)
        assertNull(tracker.onFix(leg, 0f, 3f)) // 3 m away from the leg
    }

    @Test
    fun `step length is learned from the distance between two beacon fixes`() {
        val tracker = StepProgress()
        tracker.onFix(leg, 0f, 0f)
        var progress = 0f
        repeat(5) { progress = tracker.onStep(progress, leg, east) } // real steps were 0.8 m: 4 m in 5 steps
        tracker.onFix(leg, 4f, 0f)
        assertTrue("learned ${tracker.stepLength}", tracker.stepLength > StepProgress.DEFAULT_STEP_METRES)
        assertTrue(tracker.stepLength <= 0.8f)
    }

    @Test
    fun `no step length is learned when the customer walked back and forth`() {
        val tracker = StepProgress()
        tracker.onFix(leg, 0f, 0f)
        var progress = 1f
        repeat(3) { progress = tracker.onStep(progress, leg, east) }
        progress = tracker.onStep(progress, leg, west)
        tracker.onFix(leg, 4f, 0f)
        assertEquals(StepProgress.DEFAULT_STEP_METRES, tracker.stepLength, 0.001f)
    }

    // --- BeaconProximity ------------------------------------------------------------------------

    private val uuid = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"
    private val beacons = listOf(Beacon(1, uuid, 1, 1, "Z1", 10), Beacon(2, uuid, 1, 2, "Z2", 20))
    private var now = 0L
    private fun BeaconProximity.feed(minor: Int, rssi: Int): Beacon? = feedPass(minor, rssi)?.beacon

    private fun BeaconProximity.feedPass(minor: Int, rssi: Int): BeaconPass? {
        now += 200
        return add(BeaconReading(uuid, 1, minor, rssi, now))
    }

    @Test
    fun `passing a beacon fires once, not again while still close`() {
        val proximity = BeaconProximity(beacons)
        val fired = (1..10).mapNotNull { proximity.feed(1, -58).also { proximity.feed(2, -80) } }
        assertEquals(listOf(beacons[0]), fired)
    }

    @Test
    fun `fires again after walking away and back`() {
        val proximity = BeaconProximity(beacons)
        repeat(3) { proximity.feed(1, -58) }
        repeat(4) { proximity.feed(1, -75) } // walked away
        val again = (1..3).mapNotNull { proximity.feed(1, -58) }
        assertEquals(1, again.size)
    }

    @Test
    fun `no fix when two beacons are almost equally strong or the signal is weak`() {
        val proximity = BeaconProximity(beacons)
        repeat(6) {
            assertNull(proximity.feed(1, -60))
            assertNull(proximity.feed(2, -62))
        }
        val weak = BeaconProximity(beacons)
        repeat(6) { assertNull(weak.feed(1, -70)) }
    }

    @Test
    fun `the pass time is the middle reading, minus the scanner's own smoothing delay`() {
        val proximity = BeaconProximity(beacons)
        val pass = (1..3).firstNotNullOfOrNull { proximity.feedPass(1, -58) }!!
        assertEquals(now - 100, pass.atMillis) // fires on the 2nd reading (200 ms apart): halfway between them
        val ios = BeaconProximity(beacons, sourceDelayMillis = 500)
        val late = (1..3).firstNotNullOfOrNull { ios.feedPass(1, -58) }!!
        assertEquals(now - 100 - 500, late.atMillis)
    }

    @Test
    fun `a late beacon fix keeps the steps taken after the pass and learns only from the earlier ones`() {
        val tracker = StepProgress()
        tracker.onFix(leg, 0f, 0f)
        var progress = 0f
        repeat(7) { progress = tracker.onStep(progress, leg, east) } // 5 steps to the beacon at 4 m, 2 after it
        val fixed = tracker.onFix(leg, 4f, 0f, stepsAfter = 2, advanceAfter = 1.3f)!!
        assertEquals(5.3f, fixed, 0.001f) // not pulled back to the beacon
        assertTrue("learned ${tracker.stepLength}", tracker.stepLength > StepProgress.DEFAULT_STEP_METRES) // 0.8 m/step
    }

    @Test
    fun `one strong spike is not a pass`() {
        val proximity = BeaconProximity(beacons)
        assertNull(proximity.feed(1, -80))
        assertNull(proximity.feed(1, -55))
        assertNull(proximity.feed(1, -81))
    }

    // --- StepDetectionAlgorithm -------------------------------------------------------------------

    /** Phone in the hand: gravity on one axis + a bounce of [amplitude] m/s² at [hz] steps per second. */
    private fun simulate(seconds: Float, hz: Float, amplitude: Float, noise: Float = 0.15f, seed: Int = 1): Int {
        val algorithm = StepDetectionAlgorithm()
        val random = Random(seed)
        var steps = 0
        val samples = (seconds * 50).toInt()
        for (i in 0 until samples) {
            val t = i / 50f
            val bounce = amplitude * sin(2 * PI * hz * t).toFloat()
            val n = { (random.nextFloat() - 0.5f) * 2 * noise }
            steps += algorithm.onSample((t * 1000).toLong(), 0.3f + n(), 2.0f + n(), 9.6f + bounce + n())
        }
        return steps
    }

    @Test
    fun `counts walking steps`() {
        val steps = simulate(seconds = 10f, hz = 1.8f, amplitude = 2.5f)
        assertTrue("counted $steps of 18", steps in 16..19)
    }

    @Test
    fun `standing still with the phone in the hand counts no steps`() {
        assertEquals(0, simulate(seconds = 10f, hz = 1.8f, amplitude = 0.2f))
    }

    @Test
    fun `a single bump is not a step`() {
        val algorithm = StepDetectionAlgorithm()
        var steps = 0
        for (i in 0 until 250) {
            val t = i / 50f
            val bump = if (t in 2f..2.3f) 3f * sin(PI * (t - 2f) / 0.3f).toFloat() - 1f else 0f
            steps += algorithm.onSample((t * 1000).toLong(), 0f, 0f, 9.81f + bump)
        }
        assertEquals(0, steps)
    }
}
