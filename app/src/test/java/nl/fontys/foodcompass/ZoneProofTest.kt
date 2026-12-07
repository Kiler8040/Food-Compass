package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.positioning.BeaconReading
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.positioning.ProofLevel
import nl.fontys.foodcompass.positioning.ZoneEstimate
import nl.fontys.foodcompass.positioning.ZoneEstimator
import nl.fontys.foodcompass.positioning.ZoneProof
import nl.fontys.foodcompass.positioning.ZoneSignal
import nl.fontys.foodcompass.positioning.ZoneTester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneProofTest {
    private val uuid = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"
    private val beacons = listOf(Beacon(1, uuid, 1, 1, "Z1", 1), Beacon(2, uuid, 1, 2, "Z2", 2))
    private var now = 0L
    private val names = mapOf("Z1" to "Dairy", "Z2" to "Bakery")

    private fun ZoneEstimator.window(rssi1: Int?, rssi2: Int?): ZoneEstimate {
        repeat(5) {
            now += 200
            rssi1?.let { add(BeaconReading(uuid, 1, 1, it, now)) }
            rssi2?.let { add(BeaconReading(uuid, 1, 2, it, now)) }
        }
        return evaluate(now)
    }

    @Test
    fun `estimator reports every zone heard, strongest first`() {
        val estimate = ZoneEstimator(beacons).window(-75, -60)
        assertEquals(listOf(ZoneSignal("Z2", -60), ZoneSignal("Z1", -75)), estimate.ranking)
    }

    @Test
    fun `clear and stable signal is strong proof`() {
        val estimator = ZoneEstimator(beacons)
        val proof = ZoneProof()
        var result = proof.add(estimator.window(-60, -78))
        repeat(9) { result = proof.add(estimator.window(-60, -78)) }
        assertEquals(ProofLevel.STRONG, result.level)
        assertEquals("Z1", result.zoneId)
        assertEquals(18, result.marginDb)
        assertEquals(10, result.agreeingWindows)
        assertEquals(100, result.agreementPercent)
        assertEquals("Proven: the Dairy beacon is 18 dB stronger than Bakery, in 10 of the last 10 seconds.",
            result.summary { names.getValue(it) })
    }

    @Test
    fun `just after a zone change the proof is only likely until it is stable`() {
        val estimator = ZoneEstimator(beacons)
        val proof = ZoneProof()
        repeat(10) { proof.add(estimator.window(-60, -78)) }
        var result = proof.add(estimator.window(-78, -60))
        result = proof.add(estimator.window(-78, -60)) // Z2 confirmed after two windows
        assertEquals("Z2", result.zoneId)
        assertEquals(ProofLevel.WEAK, result.level) // only 2 of 10 windows agree
        repeat(5) { result = proof.add(estimator.window(-78, -60)) }
        assertEquals(ProofLevel.LIKELY, result.level) // 7 of 10
        repeat(3) { result = proof.add(estimator.window(-78, -60)) }
        assertEquals(ProofLevel.STRONG, result.level)
    }

    @Test
    fun `two zones almost equally strong is weak proof`() {
        val estimator = ZoneEstimator(beacons)
        val proof = ZoneProof()
        repeat(3) { proof.add(estimator.window(-60, -78)) }
        val result = proof.add(estimator.window(-70, -72))
        assertEquals(ProofLevel.WEAK, result.level)
        assertEquals(2, result.marginDb)
        assertTrue(result.summary { names.getValue(it) }.startsWith("Not sure: Dairy and Bakery are almost equally strong"))
    }

    @Test
    fun `a weak beacon is never strong proof`() {
        val estimator = ZoneEstimator(beacons)
        val proof = ZoneProof()
        var result = proof.add(estimator.window(-85, null))
        repeat(9) { result = proof.add(estimator.window(-85, null)) }
        assertEquals(ProofLevel.LIKELY, result.level) // only beacon heard, but too weak for "proven"
        assertEquals("Likely: the Dairy beacon is the only one heard, in 10 of the last 10 seconds.",
            result.summary { names.getValue(it) })
    }

    @Test
    fun `manual pick and no signal are not proof`() {
        val proof = ZoneProof()
        assertEquals(ProofLevel.MANUAL, proof.add(ZoneEstimate(PositioningStatus.MANUAL, "Z1")).level)
        val none = proof.add(ZoneEstimate(PositioningStatus.UNAVAILABLE, null))
        assertEquals(ProofLevel.NONE, none.level)
        assertNull(none.ownRssi)
    }

    @Test
    fun `distance hint follows the log-distance model`() {
        val proof = ZoneProof()
        assertEquals(1.0f, proof.distance(-59), 0.01f)
        assertEquals(2.0f, proof.distance(-65), 0.01f)
        assertEquals(10.0f, proof.distance(-79), 0.01f)
    }

    // --- Zone test ---------------------------------------------------------------------------------

    @Test
    fun `zone test passes when the expected zone is confirmed with a clear lead`() {
        val estimator = ZoneEstimator(beacons)
        val tester = ZoneTester(durationMillis = 10_000)
        tester.start("Z1", "", now)
        var result = tester.add(estimator.window(-60, -75), now)
        while (result == null) result = tester.add(estimator.window(-60, -75), now)
        assertTrue(result.passed)
        assertEquals("clear", result.condition)
        assertEquals(10, result.windows)
        assertEquals(9, result.correctWindows) // the first window is still "uncertain" (hysteresis)
        assertEquals(90, result.accuracyPercent)
        assertEquals(2_000L, result.firstCorrectAfterMillis)
        assertEquals(15, result.medianMarginDb)
        assertEquals(mapOf("Z1" to 9, ZoneTester.UNCERTAIN to 1), result.answers)
        assertFalse(tester.running)
    }

    @Test
    fun `zone test fails when the app shows the neighbouring zone`() {
        val estimator = ZoneEstimator(beacons)
        val tester = ZoneTester(durationMillis = 10_000)
        tester.start("Z2", "person in between", now)
        var result = tester.add(estimator.window(-60, -75), now)
        while (result == null) result = tester.add(estimator.window(-60, -75), now)
        assertFalse(result.passed)
        assertEquals(0, result.correctWindows)
        assertEquals(-15, result.medianMarginDb)
        assertEquals(9, result.answers["Z1"])
    }

    @Test
    fun `report gives csv, confusion matrix and overall accuracy`() {
        val estimator = ZoneEstimator(beacons)
        val tester = ZoneTester(durationMillis = 10_000)
        tester.start("Z1", "clear", now)
        while (tester.add(estimator.window(-60, -75), now) == null) Unit
        tester.start("Z2", "behind shelf, aisle 2", now)
        while (tester.add(estimator.window(-75, -60), now) == null) Unit

        val csv = ZoneTester.csv(tester.results).lines()
        assertEquals(ZoneTester.CSV_HEADER, csv[0])
        assertTrue(csv[1].startsWith("1,Z1,clear,"))
        assertTrue(csv[1].endsWith(",PASS"))
        assertTrue(csv[2].startsWith("2,Z2,\"behind shelf, aisle 2\","))
        assertEquals(mapOf("Z1" to 9, ZoneTester.UNCERTAIN to 1), ZoneTester.confusion(tester.results)["Z1"])
        assertEquals(90, ZoneTester.overallAccuracy(tester.results)) // 18 of 20 windows
    }
}
