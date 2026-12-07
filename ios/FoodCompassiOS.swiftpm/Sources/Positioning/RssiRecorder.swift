import Foundation

/**
 * Records raw beacon readings for the accuracy tests. Same format as the Android app's
 * RssiRecorder.kt:
 *  - static test: stand 1, 2, 3 and 4 m from a beacon, set the label to the distance ("2 m")
 *    and record about 30 s per distance;
 *  - walk test: put tape marks on the floor every metre, start recording at the first mark and
 *    tap "Mark" at every mark you pass – the marks give the true position over time.
 * CSV columns: `time_ms,elapsed_s,event,uuid,major,minor,zone,rssi,label` (event = reading, mark or note).
 * Note: iOS delivers one value per beacon per second, already averaged by the system.
 */
struct RssiRecorder {
    static let header = "time_ms,elapsed_s,event,uuid,major,minor,zone,rssi,label"

    private var rows: [String] = []
    private var startedAt: Int64 = 0
    private let maxRows: Int

    private(set) var recording = false
    private(set) var readings = 0
    private(set) var marks = 0
    /// Free text written on every row, e.g. the distance to the beacon.
    var label = ""
    var isEmpty: Bool { rows.isEmpty }
    var full: Bool { rows.count >= maxRows }

    init(maxRows: Int = 200_000) { self.maxRows = maxRows }

    /// Starts a new recording; the previous one is discarded.
    mutating func start(now: Int64) {
        rows.removeAll(); readings = 0; marks = 0
        startedAt = now
        recording = true
    }

    mutating func stop() { recording = false }

    mutating func add(_ reading: BeaconReading, zoneId: String?) {
        guard recording, !full else { return }
        rows.append(line(reading.timestampMillis, "reading", reading.uuid.uppercased(), "\(reading.major)",
                         "\(reading.minor)", zoneId ?? "", "\(reading.rssi)"))
        readings += 1
    }

    /// The customer is at the next tape mark. Returns the number of the mark.
    @discardableResult
    mutating func mark(now: Int64) -> Int {
        guard recording, !full else { return marks }
        marks += 1
        rows.append(line(now, "mark", "", "", "", "", "", extra: "mark \(marks)"))
        return marks
    }

    /// Free-text event, e.g. "zone test 3 start · expected Z2 · person in between".
    mutating func note(now: Int64, _ text: String) {
        guard recording, !full else { return }
        rows.append(line(now, "note", "", "", "", "", "", extra: text))
    }

    func csv() -> String { ([Self.header] + rows).joined(separator: "\n") + "\n" }

    private func line(_ time: Int64, _ event: String, _ uuid: String, _ major: String, _ minor: String,
                      _ zone: String, _ rssi: String, extra: String? = nil) -> String {
        let text = [extra, label.trimmingCharacters(in: .whitespaces).isEmpty ? nil : label]
            .compactMap { $0 }.joined(separator: " · ")
        let elapsed = String(format: "%.3f", locale: Locale(identifier: "en_US_POSIX"), Double(time - startedAt) / 1000)
        return ["\(time)", elapsed, event, uuid, major, minor, zone, rssi, quote(text)].joined(separator: ",")
    }

    private func quote(_ value: String) -> String {
        guard value.contains(where: { $0 == "," || $0 == "\"" || $0 == "\n" }) else { return value }
        return "\"" + value.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }
}
