package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.positioning.BeaconReading
import nl.fontys.foodcompass.positioning.IBeaconParser
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.positioning.ZoneEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoneEstimatorTest {
    private val uuid = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"
    private val beacons = listOf(Beacon(1, uuid, 1, 1, "Z1", 1), Beacon(2, uuid, 1, 2, "Z2", 2))
    private var now = 0L

    private fun ZoneEstimator.window(rssi1: Int?, rssi2: Int?) = run {
        repeat(5) {
            now += 400
            rssi1?.let { add(BeaconReading(uuid, 1, 1, it, now)) }
            rssi2?.let { add(BeaconReading(uuid, 1, 2, it, now)) }
        }
        evaluate(now)
    }

    @Test
    fun `clear signal is confirmed only after two windows`() {
        val estimator = ZoneEstimator(beacons)
        assertEquals(PositioningStatus.UNCERTAIN, estimator.window(-60, -80).status)
        val second = estimator.window(-60, -80)
        assertEquals(PositioningStatus.CONFIRMED, second.status)
        assertEquals("Z1", second.zoneId)
    }

    @Test
    fun `median ignores a single outlier reading`() {
        val estimator = ZoneEstimator(beacons)
        estimator.window(-60, -80); estimator.window(-60, -80)
        // one -40 spike from beacon 2 must not move the customer
        listOf(-81, -40, -79).forEach { now += 400; estimator.add(BeaconReading(uuid, 1, 2, it, now)) }
        listOf(-61, -60, -59).forEach { estimator.add(BeaconReading(uuid, 1, 1, it, now)) }
        assertEquals("Z1", estimator.evaluate(now).zoneId)
    }

    @Test
    fun `near a border the zone is uncertain and the last confirmed zone is kept`() {
        val estimator = ZoneEstimator(beacons)
        estimator.window(-60, -80); estimator.window(-60, -80)
        val border = estimator.window(-70, -73) // 3 dB lead is below the 4 dB margin
        assertEquals(PositioningStatus.UNCERTAIN, border.status)
        assertEquals("Z1", border.zoneId)
    }

    @Test
    fun `hysteresis - a new zone needs two winning windows`() {
        val estimator = ZoneEstimator(beacons)
        estimator.window(-60, -80); estimator.window(-60, -80)
        val waiting = estimator.window(-80, -60) // first window for Z2: previous zone is kept
        assertEquals("Z1", waiting.zoneId)
        assertEquals(PositioningStatus.CONFIRMED, waiting.status)
        val switched = estimator.window(-80, -60)
        assertEquals(PositioningStatus.CONFIRMED, switched.status)
        assertEquals("Z2", switched.zoneId)
    }

    @Test
    fun `readings older than three seconds no longer count`() {
        val estimator = ZoneEstimator(beacons)
        estimator.window(-60, -80); estimator.window(-60, -80)
        // Walked away from beacon 1: only beacon 2 is heard now
        now += 3_500
        repeat(3) { now += 300; estimator.add(BeaconReading(uuid, 1, 2, -62, now)) }
        estimator.evaluate(now)
        now += 1_000
        estimator.add(BeaconReading(uuid, 1, 2, -61, now))
        assertEquals("Z2", estimator.evaluate(now).zoneId)
    }

    @Test
    fun `weak or missing signal gives no signal`() {
        val estimator = ZoneEstimator(beacons)
        assertEquals(PositioningStatus.NO_SIGNAL, estimator.window(-93, null).status)
        val none = estimator.window(null, null)
        assertEquals(PositioningStatus.NO_SIGNAL, none.status)
        assertNull(none.zoneId)
    }

    @Test
    fun `readings of other stores are ignored`() {
        val estimator = ZoneEstimator(beacons)
        repeat(10) { now += 400; estimator.add(BeaconReading(uuid, 99, 1, -50, now)) }
        assertEquals(PositioningStatus.NO_SIGNAL, estimator.evaluate(now).status)
    }

    @Test
    fun `iBeacon manufacturer data is parsed`() {
        val (prefix, _) = IBeaconParser.filterData(uuid)
        val data = prefix.copyOf().also {
            it[18] = 0x00; it[19] = 0x01 // major 1
            it[20] = 0x01; it[21] = 0x02 // minor 258
            it[22] = (-59).toByte()
        }
        val beacon = IBeaconParser.parse(data)!!
        assertEquals(uuid, beacon.uuid)
        assertEquals(1, beacon.major)
        assertEquals(258, beacon.minor)
        assertEquals(-59, beacon.txPower)
        assertNull(IBeaconParser.parse(byteArrayOf(0x01, 0x02)))
    }
}
