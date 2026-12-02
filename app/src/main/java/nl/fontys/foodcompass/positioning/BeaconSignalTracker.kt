package nl.fontys.foodcompass.positioning

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.beaconKey
import kotlin.math.roundToInt

/** Live signal figures for one beacon, shown on the beacon check screen. */
data class BeaconSignal(
    val key: String,
    val uuid: String,
    val major: Int,
    val minor: Int,
    /** Matching entry in the store data, or null for an iBeacon the store does not know. */
    val beacon: Beacon?,
    val lastRssi: Int?,
    /** Median of the last few readings: the same value the [ZoneEstimator] uses. */
    val medianRssi: Int?,
    val minRssi: Int?,
    val maxRssi: Int?,
    val samples: Int,
    val perSecond: Float,
    val lastSeenAgoMillis: Long?,
    /** "Measured power" the beacon advertises (expected RSSI at 1 m). */
    val txPower: Int?,
) {
    val heard: Boolean get() = lastRssi != null
}

/**
 * Keeps the recent readings per beacon for calibration (pure Kotlin, unit-tested).
 * Store beacons are always listed, also when they are not heard; any other iBeacon that is
 * heard is listed after them, so a beacon with a wrong UUID / major / minor is easy to spot.
 */
class BeaconSignalTracker(
    beacons: List<Beacon>,
    private val historyMillis: Long = 12_000,
    private val medianOf: Int = 5,
) {
    private val storeBeacons = beacons.sortedWith(compareBy({ it.major }, { it.minor }))
    private val storeKeys = storeBeacons.map { it.key }.toSet()
    private val history = LinkedHashMap<String, ArrayDeque<BeaconReading>>()
    private val firstSeen = HashMap<String, Long>()

    fun add(reading: BeaconReading) {
        val key = beaconKey(reading.uuid, reading.major, reading.minor)
        history.getOrPut(key) { ArrayDeque() }.addLast(reading)
        firstSeen.putIfAbsent(key, reading.timestampMillis)
    }

    fun snapshot(nowMillis: Long): List<BeaconSignal> {
        prune(nowMillis)
        val known = storeBeacons.map { signal(it.key, it.uuid, it.major, it.minor, it, nowMillis) }
        val others = history.filterKeys { it !in storeKeys }.values.map { buffer ->
            val r = buffer.last()
            signal(beaconKey(r.uuid, r.major, r.minor), r.uuid.uppercase(), r.major, r.minor, null, nowMillis)
        }.sortedByDescending { it.medianRssi }
        return known + others
    }

    /** Average RSSI and number of readings since [fromMillis]; used for the 1 m measurement. */
    fun average(key: String, fromMillis: Long): Pair<Int, Int>? {
        val values = history[key]?.filter { it.timestampMillis >= fromMillis }?.map { it.rssi }.orEmpty()
        return if (values.isEmpty()) null else values.average().roundToInt() to values.size
    }

    fun clear() {
        history.clear(); firstSeen.clear()
    }

    private fun prune(nowMillis: Long) {
        val iterator = history.entries.iterator()
        while (iterator.hasNext()) {
            val (key, buffer) = iterator.next()
            while (buffer.isNotEmpty() && nowMillis - buffer.first().timestampMillis > historyMillis) buffer.removeFirst()
            if (buffer.isEmpty()) {
                iterator.remove(); firstSeen.remove(key)
            }
        }
    }

    private fun signal(key: String, uuid: String, major: Int, minor: Int, beacon: Beacon?, nowMillis: Long): BeaconSignal {
        val buffer = history[key]
        if (buffer.isNullOrEmpty()) {
            return BeaconSignal(key, uuid, major, minor, beacon, null, null, null, null, 0, 0f, null, null)
        }
        val rssi = buffer.map { it.rssi }
        val spanMillis = (nowMillis - (firstSeen[key] ?: nowMillis)).coerceIn(1_000, historyMillis)
        return BeaconSignal(
            key = key,
            uuid = uuid,
            major = major,
            minor = minor,
            beacon = beacon,
            lastRssi = rssi.last(),
            medianRssi = median(rssi.takeLast(medianOf)),
            minRssi = rssi.min(),
            maxRssi = rssi.max(),
            samples = rssi.size,
            perSecond = rssi.size * 1000f / spanMillis,
            lastSeenAgoMillis = nowMillis - buffer.last().timestampMillis,
            txPower = buffer.last().txPower,
        )
    }

    private fun median(values: List<Int>): Int {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
