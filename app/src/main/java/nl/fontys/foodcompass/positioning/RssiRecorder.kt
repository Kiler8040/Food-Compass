package nl.fontys.foodcompass.positioning

import java.util.Locale

/**
 * Records raw beacon readings for the accuracy tests (pure Kotlin, unit-tested):
 *  - static test: stand 1, 2, 3 and 4 m from a beacon, set the label to the distance ("2 m")
 *    and record about 30 s per distance;
 *  - walk test: put tape marks on the floor every metre, start recording at the first mark and
 *    tap "Mark" at every mark you pass – the marks give the true position over time.
 * The result is a CSV file that opens in Excel / Google Sheets:
 * `time_ms,elapsed_s,event,uuid,major,minor,zone,rssi,label` (event = reading, mark or note).
 */
class RssiRecorder(private val maxRows: Int = 200_000) {
    private val rows = ArrayList<String>()
    private var startedAt = 0L

    var recording: Boolean = false
        private set
    var readings: Int = 0
        private set
    var marks: Int = 0
        private set
    /** Free text written on every row, e.g. the distance to the beacon. */
    var label: String = ""
    val full: Boolean get() = rows.size >= maxRows
    val isEmpty: Boolean get() = rows.isEmpty()

    /** Starts a new recording; the previous one is discarded. */
    fun start(nowMillis: Long) {
        rows.clear(); readings = 0; marks = 0
        startedAt = nowMillis
        recording = true
    }

    fun stop() {
        recording = false
    }

    fun add(reading: BeaconReading, zoneId: String?) {
        if (!recording || full) return
        rows += line(reading.timestampMillis, "reading", reading.uuid.uppercase(), reading.major.toString(),
            reading.minor.toString(), zoneId.orEmpty(), reading.rssi.toString())
        readings++
    }

    /** The customer is at the next tape mark. Returns the number of the mark. */
    fun mark(nowMillis: Long): Int {
        if (!recording || full) return marks
        marks++
        rows += line(nowMillis, "mark", "", "", "", "", "", extra = "mark $marks")
        return marks
    }

    /** Free-text event, e.g. "zone test 3 start · expected Z2 · person in between". */
    fun note(nowMillis: Long, text: String) {
        if (!recording || full) return
        rows += line(nowMillis, "note", "", "", "", "", "", extra = text)
    }

    fun csv(): String = buildString {
        append(HEADER).append('\n')
        rows.forEach { append(it).append('\n') }
    }

    private fun line(
        time: Long, event: String, uuid: String, major: String, minor: String, zone: String, rssi: String,
        extra: String? = null,
    ): String {
        val text = listOfNotNull(extra, label.takeIf { it.isNotBlank() }).joinToString(" · ")
        return listOf(
            time.toString(),
            String.format(Locale.US, "%.3f", (time - startedAt) / 1000.0),
            event, uuid, major, minor, zone, rssi, quote(text),
        ).joinToString(",")
    }

    private fun quote(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    companion object {
        const val HEADER = "time_ms,elapsed_s,event,uuid,major,minor,zone,rssi,label"
    }
}
