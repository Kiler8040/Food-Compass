package nl.fontys.foodcompass.positioning

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.beaconKey

/** One advertisement received from a beacon. */
data class BeaconReading(
    val uuid: String,
    val major: Int,
    val minor: Int,
    val rssi: Int,
    val timestampMillis: Long,
    /** "Measured power" the beacon advertises (expected RSSI at 1 m), if known. */
    val txPower: Int? = null,
)

/** The five outcomes of the zone determination loop (BLE Zone Detection design, flowchart). */
enum class PositioningStatus {
    /** Strong, clear and stable signal: zone is known. */
    CONFIRMED,
    /** Beacons heard, but not clear enough – keep the last confirmed zone and offer a manual pick. */
    UNCERTAIN,
    /** No (strong enough) beacon heard. */
    NO_SIGNAL,
    /** The customer picked the zone by hand. */
    MANUAL,
    /** "Blocked" in the design: Bluetooth is off, unsupported or permissions are missing – manual pick only. */
    UNAVAILABLE,
}

data class ZoneEstimate(
    val status: PositioningStatus,
    /** Zone to navigate from: confirmed/manual zone, or the last confirmed one while uncertain. */
    val zoneId: String?,
    val strongestRssi: Int? = null,
    /** dB lead of the strongest zone over the next one. */
    val marginDb: Int? = null,
    val timestampMillis: Long = 0L,
    val reason: String? = null,
    /**
     * Two zones that stayed almost equally strong for [ZoneEstimator.windowsToConfirm] windows in a
     * row: the customer is between their beacons (e.g. in the pickup row between two zones).
     */
    val between: Set<String>? = null,
    /**
     * Every zone heard in this window, strongest first (median RSSI of its beacon). This is the
     * evidence behind the decision; [ZoneProof] turns it into "why the app thinks you are here".
     */
    val ranking: List<ZoneSignal> = emptyList(),
)

/** Median RSSI of one zone's beacon in one window. */
data class ZoneSignal(val zoneId: String, val rssi: Int)

/**
 * Pure zone estimator (no Android code, fully unit-tested). Every [evaluate] call is one window:
 *  1. take the median of the last [samplesPerBeacon] RSSI readings per beacon (one reading can
 *     jump several dB when a person or shelf blocks the signal);
 *  2. the strongest zone must be strong enough ([minRssi]),
 *  3. lead the next zone by [minMarginDb],
 *  4. and win [windowsToConfirm] windows in a row (hysteresis – no flipping at zone borders);
 *     until then the previous zone is kept ("new zone waits one more window").
 * A failed check gives NO_SIGNAL or UNCERTAIN instead of a guess, and the last confirmed zone is kept.
 * Thresholds: above −90 dBm (design document, section 4.2) and ≥ 4 dB ahead of the next zone.
 * With the original design values (median of 5, 6 dB, readings kept 8 s, 2-second windows) a zone
 * change took 3–7 s in the first walk test with the real TEL0168 beacons: they are only 2 m apart,
 * so neighbouring zones rarely differ by 6 dB. Now: median of 3, readings kept 3 s and 1-second
 * windows (PositioningEngine), so a zone change should be confirmed after about 1–2.5 s.
 * TODO(smart industry): check these values in the next walk test.
 */
class ZoneEstimator(
    beacons: List<Beacon>,
    private val samplesPerBeacon: Int = 3,
    private val minRssi: Int = -90,
    private val minMarginDb: Int = 4,
    val windowsToConfirm: Int = 2,
    private val maxReadingAgeMillis: Long = 3_000,
) {
    private val zoneByBeacon: Map<String, String> = beacons.associate { it.key to it.zoneId }
    private val readings = HashMap<String, ArrayDeque<BeaconReading>>()

    private var confirmedZone: String? = null
    private var candidateZone: String? = null
    private var candidateWins = 0
    private var tiedPair: Set<String>? = null
    private var tiedWins = 0

    val lastConfirmedZone: String? get() = confirmedZone

    /** Feed one reading. Readings from unknown beacons (other stores, other devices) are ignored. */
    fun add(reading: BeaconReading) {
        val key = beaconKey(reading.uuid, reading.major, reading.minor)
        if (key !in zoneByBeacon) return
        val buffer = readings.getOrPut(key) { ArrayDeque() }
        buffer.addLast(reading)
        while (buffer.size > samplesPerBeacon) buffer.removeFirst()
    }

    /** Close the current window and decide. */
    fun evaluate(nowMillis: Long): ZoneEstimate {
        val estimate = decide(nowMillis)
        return estimate.copy(ranking = lastRanking)
    }

    private var lastRanking: List<ZoneSignal> = emptyList()

    private fun decide(nowMillis: Long): ZoneEstimate {
        // Drop old readings: a beacon we walked away from must not keep winning.
        readings.values.forEach { buffer ->
            while (buffer.isNotEmpty() && nowMillis - buffer.first().timestampMillis > maxReadingAgeMillis) buffer.removeFirst()
        }

        val zoneStrength: Map<String, Int> = readings
            .filterValues { it.isNotEmpty() }
            .map { (key, buffer) -> zoneByBeacon.getValue(key) to median(buffer.map { it.rssi }) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, values) -> values.max() }

        val ranked = zoneStrength.entries.sortedByDescending { it.value }
        lastRanking = ranked.map { ZoneSignal(it.key, it.value) }
        val strongest = ranked.firstOrNull()
        val margin = strongest?.let { s -> ranked.getOrNull(1)?.let { s.value - it.value } ?: (s.value - NOISE_FLOOR) }

        if (strongest == null || strongest.value < minRssi) {
            resetCandidate()
            resetTie()
            return ZoneEstimate(
                status = PositioningStatus.NO_SIGNAL,
                zoneId = confirmedZone,
                strongestRssi = strongest?.value,
                timestampMillis = nowMillis,
                reason = if (strongest == null) "No beacon heard" else "Signal too weak (${strongest.value} dBm)",
            )
        }

        if (margin != null && margin < minMarginDb) {
            resetCandidate()
            val pair = ranked.getOrNull(1)?.let { setOf(strongest.key, it.key) }
            if (pair != null && pair == tiedPair) tiedWins++ else {
                tiedPair = pair; tiedWins = if (pair != null) 1 else 0
            }
            return ZoneEstimate(
                status = PositioningStatus.UNCERTAIN,
                zoneId = confirmedZone,
                strongestRssi = strongest.value,
                marginDb = margin,
                timestampMillis = nowMillis,
                reason = "Two zones are almost equally strong",
                between = tiedPair?.takeIf { tiedWins >= windowsToConfirm },
            )
        }

        resetTie()
        if (strongest.key == confirmedZone) {
            resetCandidate()
        } else {
            if (strongest.key == candidateZone) candidateWins++ else {
                candidateZone = strongest.key; candidateWins = 1
            }
            if (candidateWins >= windowsToConfirm) {
                confirmedZone = strongest.key
                resetCandidate()
            } else {
                // "Keep the previous zone – new zone waits one more window"
                return ZoneEstimate(
                    status = if (confirmedZone != null) PositioningStatus.CONFIRMED else PositioningStatus.UNCERTAIN,
                    zoneId = confirmedZone,
                    strongestRssi = strongest.value,
                    marginDb = margin,
                    timestampMillis = nowMillis,
                    reason = "Waiting for a stable signal",
                )
            }
        }

        return ZoneEstimate(
            status = PositioningStatus.CONFIRMED,
            zoneId = confirmedZone,
            strongestRssi = strongest.value,
            marginDb = margin,
            timestampMillis = nowMillis,
        )
    }

    /** A manual pick also becomes the reference for hysteresis. */
    fun overrideZone(zoneId: String) {
        confirmedZone = zoneId
        resetCandidate()
    }

    fun reset() {
        readings.clear(); confirmedZone = null; resetCandidate(); resetTie()
    }

    private fun resetTie() {
        tiedPair = null; tiedWins = 0
    }

    private fun resetCandidate() {
        candidateZone = null; candidateWins = 0
    }

    private fun median(values: List<Int>): Int {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    private companion object {
        /** Used as "second zone" when only one zone is heard. */
        const val NOISE_FLOOR = -100
    }
}
