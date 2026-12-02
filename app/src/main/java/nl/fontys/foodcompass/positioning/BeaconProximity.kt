package nl.fontys.foodcompass.positioning

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.beaconKey

/**
 * The customer walked past [beacon]. [atMillis] is the estimated moment they were next to it:
 * the decision uses the median of a few readings, so it is made a little after the pass.
 */
data class BeaconPass(val beacon: Beacon, val atMillis: Long)

/**
 * Detects the moment the customer walks past a beacon (pure Kotlin, unit-tested).
 * The zone logic ([ZoneEstimator]) answers "which zone"; this answers "right next to beacon X",
 * which is precise enough (about 1 m) to correct the step counting in [StepProgress].
 *
 * A beacon counts as passed when the median of its last [samplesPerBeacon] readings is at least
 * [nearRssi] and [leadDb] stronger than every other beacon. It fires once per pass: it is armed
 * again only after its signal dropped [releaseDb] below [nearRssi] (hysteresis), so standing
 * next to a beacon or walking on does not pull the dot back to it again and again.
 *
 * TEL0168 advertises −59 dBm at 1 m; −63 dBm is roughly 1–1.5 m in free space.
 * The pass time is the time of the middle reading of the window, minus [sourceDelayMillis] for
 * scanners that already average the signal themselves (iOS ranging: about 1 s per value).
 * TODO(smart industry): tune [nearRssi] and [leadDb] with the static test (1–4 m from a beacon).
 */
class BeaconProximity(
    beacons: List<Beacon>,
    private val nearRssi: Int = -63,
    private val leadDb: Int = 6,
    private val releaseDb: Int = 5,
    private val samplesPerBeacon: Int = 3,
    private val maxReadingAgeMillis: Long = 2_000,
    private val sourceDelayMillis: Long = 0,
) {
    private val beaconByKey: Map<String, Beacon> = beacons.associateBy { it.key }
    private val readings = HashMap<String, ArrayDeque<BeaconReading>>()
    private val disarmed = HashSet<String>()

    /** Feed one reading; returns the pass when the customer is right next to the beacon (once per pass). */
    fun add(reading: BeaconReading): BeaconPass? {
        val key = beaconKey(reading.uuid, reading.major, reading.minor)
        val beacon = beaconByKey[key] ?: return null
        val buffer = readings.getOrPut(key) { ArrayDeque() }
        buffer.addLast(reading)
        while (buffer.size > samplesPerBeacon) buffer.removeFirst()
        dropOld(reading.timestampMillis)

        val own = medianOf(key) ?: return null
        if (key in disarmed) {
            if (own < nearRssi - releaseDb) disarmed.remove(key)
            return null
        }
        if (buffer.size < MIN_SAMPLES || own < nearRssi) return null
        val strongestOther = readings.keys.filter { it != key }.mapNotNull(::medianOf).maxOrNull()
        if (strongestOther != null && own - strongestOther < leadDb) return null
        disarmed += key
        // Middle of the readings in the window (in time) ≈ the moment the customer was closest.
        val middle = (buffer[(buffer.size - 1) / 2].timestampMillis + buffer[buffer.size / 2].timestampMillis) / 2
        return BeaconPass(beacon, middle - sourceDelayMillis)
    }

    fun reset() {
        readings.clear()
        disarmed.clear()
    }

    private fun dropOld(nowMillis: Long) {
        readings.forEach { (key, buffer) ->
            while (buffer.isNotEmpty() && nowMillis - buffer.first().timestampMillis > maxReadingAgeMillis) buffer.removeFirst()
            // Not heard for a while: the customer has left it, so the next pass counts again.
            if (buffer.isEmpty()) disarmed.remove(key)
        }
    }

    private fun medianOf(key: String): Int? {
        val sorted = readings[key]?.map { it.rssi }?.sorted()?.takeIf { it.isNotEmpty() } ?: return null
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    private companion object {
        const val MIN_SAMPLES = 2
    }
}
