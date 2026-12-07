package nl.fontys.foodcompass.positioning

import kotlin.math.pow
import kotlin.math.roundToInt

/** How sure the app is that the customer is in the zone it shows. */
enum class ProofLevel {
    /** Own beacon clearly strongest (≥ [ZoneProof.strongMarginDb]) in most recent windows. */
    STRONG,
    /** Own beacon strongest by the normal margin in more than half of the recent windows. */
    LIKELY,
    /** A zone is shown, but the signals do not back it up well (between two zones, weak or old). */
    WEAK,
    /** The customer picked the zone by hand: nothing was measured. */
    MANUAL,
    /** No zone: no store beacon heard, Bluetooth off or no permission. */
    NONE,
}

/**
 * The evidence for one zone decision, in numbers the customer can check on screen:
 * "the beacon of your zone is 12 dB stronger than the next one, in 9 of the last 10 seconds".
 */
data class ZoneProofResult(
    val zoneId: String?,
    val level: ProofLevel,
    /** Median RSSI of the shown zone's beacon in the latest window; null if it was not heard. */
    val ownRssi: Int?,
    val runnerUpZone: String?,
    val runnerUpRssi: Int?,
    /** dB lead of the shown zone over the next zone (negative: another zone is stronger now). */
    val marginDb: Int?,
    /** Recent windows in which the shown zone was the strongest one. */
    val agreeingWindows: Int,
    val windows: Int,
    /** Rough distance to the zone's beacon (log-distance model); only a hint, never used to decide. */
    val distanceMetres: Float?,
    /** All zones heard in the latest window, strongest first. */
    val ranking: List<ZoneSignal>,
) {
    val agreementPercent: Int get() = if (windows == 0) 0 else (agreeingWindows * 100f / windows).roundToInt()

    /** One sentence for the customer; [zoneName] turns a zone id into its name. */
    fun summary(zoneName: (String) -> String): String {
        val here = zoneId?.let(zoneName)
        return when (level) {
            ProofLevel.STRONG, ProofLevel.LIKELY -> buildString {
                append(if (level == ProofLevel.STRONG) "Proven: " else "Likely: ")
                append("the $here beacon is ")
                append(if (runnerUpZone != null) "$marginDb dB stronger than ${zoneName(runnerUpZone)}" else "the only one heard")
                append(", in $agreeingWindows of the last $windows seconds.")
            }
            ProofLevel.WEAK -> when {
                ownRssi == null -> "Not sure: the $here beacon is not heard right now. Walk a few steps or tap your zone on the map."
                runnerUpZone != null && (marginDb ?: 0) < 0 ->
                    "Not sure: ${zoneName(runnerUpZone)} is stronger right now – you may be walking into it."
                runnerUpZone != null ->
                    "Not sure: $here and ${zoneName(runnerUpZone)} are almost equally strong – you are probably between them."
                else -> "Not sure yet: the signal is not stable. Stand still for a few seconds."
            }
            ProofLevel.MANUAL -> "You picked $here yourself – this is not measured."
            ProofLevel.NONE -> "No store beacon heard. Check Bluetooth, or tap your zone on the map."
        }
    }
}

/**
 * Turns the stream of [ZoneEstimate]s (one per 1 s window) into proof that the customer is in the
 * zone the app shows (pure Kotlin, unit-tested). It looks at three things:
 *  1. strength – is the zone's own beacon loud enough ([strongRssi])?
 *  2. lead – how many dB is it ahead of the next zone ([strongMarginDb] / [likelyMarginDb])?
 *  3. stability – in how many of the last [historySize] windows was it the strongest?
 * A rough distance (log-distance path loss from the beacons' measured power −59 dBm at 1 m) is
 * shown as a hint only: RSSI changes too much with bodies and shelves to measure metres.
 */
class ZoneProof(
    private val historySize: Int = 10,
    val strongMarginDb: Int = 8,
    val likelyMarginDb: Int = 4,
    private val strongRssi: Int = -80,
    private val minRssi: Int = -90,
    private val strongAgreement: Float = 0.8f,
    private val likelyAgreement: Float = 0.6f,
    private val minWindowsForStrong: Int = 5,
    private val measuredPowerAt1m: Int = -59,
    private val pathLossExponent: Double = 2.0,
) {
    /** Strongest zone per recent window (null = nothing loud enough). */
    private val history = ArrayDeque<String?>()

    fun reset() = history.clear()

    fun add(estimate: ZoneEstimate): ZoneProofResult {
        val strongest = estimate.ranking.firstOrNull()?.takeIf { it.rssi >= minRssi }?.zoneId
        history.addLast(strongest)
        while (history.size > historySize) history.removeFirst()
        return evaluate(estimate)
    }

    private fun evaluate(estimate: ZoneEstimate): ZoneProofResult {
        val zone = estimate.zoneId
        val ranking = estimate.ranking
        val own = zone?.let { z -> ranking.firstOrNull { it.zoneId == z } }
        val other = ranking.firstOrNull { it.zoneId != zone }
        val margin = own?.let { o -> other?.let { o.rssi - it.rssi } ?: (o.rssi - NOISE_FLOOR) }
        val agreeing = if (zone == null) 0 else history.count { it == zone }
        val windows = history.size

        val level = when {
            estimate.status == PositioningStatus.MANUAL -> ProofLevel.MANUAL
            zone == null || estimate.status == PositioningStatus.UNAVAILABLE -> ProofLevel.NONE
            own == null || margin == null -> ProofLevel.WEAK
            margin >= strongMarginDb && own.rssi >= strongRssi &&
                windows >= minWindowsForStrong && agreeing >= strongAgreement * windows -> ProofLevel.STRONG
            margin >= likelyMarginDb && agreeing >= likelyAgreement * windows -> ProofLevel.LIKELY
            else -> ProofLevel.WEAK
        }
        return ZoneProofResult(
            zoneId = zone,
            level = level,
            ownRssi = own?.rssi,
            runnerUpZone = other?.zoneId,
            runnerUpRssi = other?.rssi,
            marginDb = margin,
            agreeingWindows = agreeing,
            windows = windows,
            distanceMetres = own?.let { distance(it.rssi) },
            ranking = ranking,
        )
    }

    /** d = 10^((P1m − RSSI) / (10·n)), rounded to 0.1 m and kept between 0.1 and 30 m. */
    fun distance(rssi: Int): Float {
        val metres = 10.0.pow((measuredPowerAt1m - rssi) / (10.0 * pathLossExponent))
        return ((metres * 10).roundToInt() / 10f).coerceIn(0.1f, 30f)
    }

    private companion object {
        /** Same value as in [ZoneEstimator]: "second zone" when only one zone is heard. */
        const val NOISE_FLOOR = -100
    }
}
