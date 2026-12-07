package nl.fontys.foodcompass.positioning

import java.util.Locale
import kotlin.math.roundToInt

/** Result of one zone test: the tester stood in [expectedZone] for the whole test. */
data class ZoneTestResult(
    val number: Int,
    val expectedZone: String,
    /** What was special about this run, e.g. "clear", "person in between", "behind shelf". */
    val condition: String,
    val startedAtMillis: Long,
    val windows: Int,
    /** Windows in which the app confirmed exactly [expectedZone]. */
    val correctWindows: Int,
    /** Time from the start until the app first confirmed [expectedZone]; null = never. */
    val firstCorrectAfterMillis: Long?,
    /** Median RSSI of the expected zone's beacon over the test (null = never heard). */
    val medianOwnRssi: Int?,
    /** Median dB lead of the expected zone over the strongest other zone. */
    val medianMarginDb: Int?,
    /** How often each answer was given: zone id, or "uncertain" / "no signal". */
    val answers: Map<String, Int>,
    val passed: Boolean,
) {
    val accuracyPercent: Int get() = if (windows == 0) 0 else (correctWindows * 100f / windows).roundToInt()
}

/**
 * Zone test for the team (BLE positioning accuracy, issues #155 / #191): stand on the tape mark of
 * a zone, press Start, stay there for [durationMillis]. Every 1 s window of the real
 * [ZoneEstimator] is scored. Pass rule: the expected zone is confirmed in at least
 * [passAccuracy] of the windows AND its beacon leads by at least [passMarginDb] dB (median).
 * Repeat per zone and per condition (clear / person in between / behind a shelf) to get the
 * accuracy table and confusion matrix of the test report.
 */
class ZoneTester(
    val durationMillis: Long = 15_000,
    private val passAccuracy: Float = 0.8f,
    private val passMarginDb: Int = 4,
) {
    private var expected: String? = null
    private var condition = ""
    private var startedAt = 0L
    private val estimates = ArrayList<ZoneEstimate>()
    private val _results = ArrayList<ZoneTestResult>()

    val results: List<ZoneTestResult> get() = _results
    val running: Boolean get() = expected != null

    fun start(expectedZone: String, condition: String, nowMillis: Long) {
        expected = expectedZone
        this.condition = condition.trim().ifEmpty { "clear" }
        startedAt = nowMillis
        estimates.clear()
    }

    fun cancel() {
        expected = null
        estimates.clear()
    }

    /** 0…1 of the running test. */
    fun progress(nowMillis: Long): Float =
        if (!running) 0f else ((nowMillis - startedAt).toFloat() / durationMillis).coerceIn(0f, 1f)

    /** Feed one window; returns the result when the test has just finished. */
    fun add(estimate: ZoneEstimate, nowMillis: Long): ZoneTestResult? {
        val zone = expected ?: return null
        if (estimate.timestampMillis >= startedAt) estimates += estimate
        if (nowMillis - startedAt < durationMillis) return null
        val result = score(zone)
        _results += result
        expected = null
        return result
    }

    fun clearResults() = _results.clear()

    private fun score(zone: String): ZoneTestResult {
        val correct = estimates.filter { it.isCorrect(zone) }
        val own = estimates.mapNotNull { e -> e.ranking.firstOrNull { it.zoneId == zone }?.rssi }
        val margins = estimates.mapNotNull { e ->
            val o = e.ranking.firstOrNull { it.zoneId == zone } ?: return@mapNotNull null
            o.rssi - (e.ranking.firstOrNull { it.zoneId != zone }?.rssi ?: NOISE_FLOOR)
        }
        val answers = estimates.groupingBy { it.answer() }.eachCount()
        val medianMargin = median(margins)
        val accuracy = if (estimates.isEmpty()) 0f else correct.size.toFloat() / estimates.size
        return ZoneTestResult(
            number = _results.size + 1,
            expectedZone = zone,
            condition = condition,
            startedAtMillis = startedAt,
            windows = estimates.size,
            correctWindows = correct.size,
            firstCorrectAfterMillis = correct.firstOrNull()?.let { it.timestampMillis - startedAt },
            medianOwnRssi = median(own),
            medianMarginDb = medianMargin,
            answers = answers,
            passed = estimates.isNotEmpty() && accuracy >= passAccuracy && (medianMargin ?: Int.MIN_VALUE) >= passMarginDb,
        )
    }

    private fun ZoneEstimate.isCorrect(zone: String) = status == PositioningStatus.CONFIRMED && zoneId == zone

    private fun ZoneEstimate.answer(): String = when (status) {
        PositioningStatus.CONFIRMED -> zoneId ?: UNCERTAIN
        PositioningStatus.NO_SIGNAL, PositioningStatus.UNAVAILABLE -> NO_SIGNAL
        else -> UNCERTAIN
    }

    companion object {
        const val UNCERTAIN = "uncertain"
        const val NO_SIGNAL = "no signal"
        private const val NOISE_FLOOR = -100

        const val CSV_HEADER =
            "test,expected_zone,condition,started_ms,windows,correct,accuracy_pct,first_correct_s,median_rssi,median_margin_db,answers,result"

        fun csv(results: List<ZoneTestResult>): String = buildString {
            append(CSV_HEADER).append('\n')
            results.forEach { r ->
                val answers = r.answers.entries.sortedByDescending { it.value }.joinToString(" ") { "${it.key}=${it.value}" }
                append(
                    listOf(
                        r.number.toString(), r.expectedZone, quote(r.condition), r.startedAtMillis.toString(),
                        r.windows.toString(), r.correctWindows.toString(), r.accuracyPercent.toString(),
                        r.firstCorrectAfterMillis?.let { String.format(Locale.US, "%.1f", it / 1000.0) }.orEmpty(),
                        r.medianOwnRssi?.toString().orEmpty(), r.medianMarginDb?.toString().orEmpty(),
                        quote(answers), if (r.passed) "PASS" else "FAIL",
                    ).joinToString(","),
                ).append('\n')
            }
        }

        /** Expected zone → (answer → windows), for the confusion matrix in the test report. */
        fun confusion(results: List<ZoneTestResult>): Map<String, Map<String, Int>> =
            results.groupBy { it.expectedZone }.mapValues { (_, runs) ->
                runs.flatMap { it.answers.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
            }

        /** Correct windows / all windows over every run, in percent. */
        fun overallAccuracy(results: List<ZoneTestResult>): Int {
            val windows = results.sumOf { it.windows }
            return if (windows == 0) 0 else (results.sumOf { it.correctWindows } * 100f / windows).roundToInt()
        }

        private fun median(values: List<Int>): Int? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
        }

        private fun quote(value: String): String =
            if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
