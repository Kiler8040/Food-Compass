package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.positioning.BeaconReading
import nl.fontys.foodcompass.positioning.BeaconSignalTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaconSignalTrackerTest {
    private val uuid = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"
    private val beacons = listOf(Beacon(2, uuid, 1, 2, "Z2", 2), Beacon(1, uuid, 1, 1, "Z1", 1))

    @Test
    fun `store beacons are listed in minor order even when not heard`() {
        val signals = BeaconSignalTracker(beacons).snapshot(1_000)
        assertEquals(listOf(1, 2), signals.map { it.minor })
        assertFalse(signals.any { it.heard })
    }

    @Test
    fun `median uses the last five readings like the zone estimator`() {
        val tracker = BeaconSignalTracker(beacons)
        listOf(-90, -90, -60, -61, -40, -62, -63).forEachIndexed { i, rssi ->
            tracker.add(BeaconReading(uuid, 1, 1, rssi, 1_000L + i * 200))
        }
        val z1 = tracker.snapshot(2_400).first()
        assertEquals(-61, z1.medianRssi)
        assertEquals(-63, z1.lastRssi)
        assertEquals(-90, z1.minRssi)
        assertEquals(-40, z1.maxRssi)
        assertEquals(7, z1.samples)
    }

    @Test
    fun `unknown iBeacons are listed after the store beacons`() {
        val tracker = BeaconSignalTracker(beacons)
        tracker.add(BeaconReading(uuid, 1, 9, -70, 1_000))
        tracker.add(BeaconReading("11111111-2222-3333-4444-555555555555", 4, 1, -50, 1_000))
        val signals = tracker.snapshot(1_500)
        assertEquals(4, signals.size)
        assertNull(signals[2].beacon)
        assertEquals(-50, signals[2].medianRssi) // strongest unknown first
        assertEquals(9, signals[3].minor)
    }

    @Test
    fun `old readings are dropped`() {
        val tracker = BeaconSignalTracker(beacons, historyMillis = 5_000)
        tracker.add(BeaconReading(uuid, 1, 1, -60, 1_000))
        assertTrue(tracker.snapshot(5_000).first().heard)
        assertFalse(tracker.snapshot(7_000).first().heard)
    }

    @Test
    fun `rate and one metre average are computed from recent readings`() {
        val tracker = BeaconSignalTracker(beacons)
        repeat(10) { tracker.add(BeaconReading(uuid, 1, 2, if (it < 5) -80 else -60, 1_000L + it * 250)) }
        val z2 = tracker.snapshot(3_500)[1]
        assertEquals(4f, z2.perSecond, 0.01f)
        assertEquals(-60 to 5, tracker.average(z2.key, fromMillis = 2_250))
        assertNull(tracker.average(z2.key, fromMillis = 10_000))
    }
}
