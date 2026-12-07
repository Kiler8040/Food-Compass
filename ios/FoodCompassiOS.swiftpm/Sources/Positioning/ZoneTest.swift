import Foundation

/// Result of one zone test: the tester stood in [expectedZone] for the whole test.
struct ZoneTestResult: Identifiable, Equatable, Sendable {
    var id: Int { number }
    let number: Int
    let expectedZone: String
    /// What was special about this run, e.g. "clear", "person in between", "behind shelf".
    let condition: String
    let startedAtMillis: Int64
    let windows: Int
    /// Windows in which the app confirmed exactly [expectedZone].
    let correctWindows: Int
    /// Time from the start until the app first confirmed [expectedZone]; nil = never.
    let firstCorrectAfterMillis: Int64?
    let medianOwnRssi: Int?
    /// Median dB lead of the expected zone over the strongest other zone.
    let medianMarginDb: Int?
    /// How often each answer was given: zone id, or "uncertain" / "no signal".
    let answers: [String: Int]
    let passed: Bool

    var accuracyPercent: Int { windows == 0 ? 0 : Int((Double(correctWindows) * 100 / Double(windows)).rounded()) }
}

/**
 * Zone test for the team (issues #155 / #191), same rules as Android ZoneTest.kt: stand on the
 * tape mark of a zone, press Start, stay 15 s. PASS = expected zone confirmed in ≥ 80 % of the
 * 1 s windows and its beacon ≥ 4 dB ahead (median).
 */
final class ZoneTester {
    static let uncertain = "uncertain"
    static let noSignal = "no signal"
    static let csvHeader =
        "test,expected_zone,condition,started_ms,windows,correct,accuracy_pct,first_correct_s,median_rssi,median_margin_db,answers,result"

    let durationMillis: Int64
    private let passAccuracy: Double
    private let passMarginDb: Int
    private var expected: String?
    private var condition = ""
    private var startedAt: Int64 = 0
    private var estimates: [ZoneEstimate] = []
    private(set) var results: [ZoneTestResult] = []

    init(durationMillis: Int64 = 15_000, passAccuracy: Double = 0.8, passMarginDb: Int = 4) {
        self.durationMillis = durationMillis
        self.passAccuracy = passAccuracy
        self.passMarginDb = passMarginDb
    }

    var running: Bool { expected != nil }

    func start(expectedZone: String, condition: String, now: Int64) {
        expected = expectedZone
        let trimmed = condition.trimmingCharacters(in: .whitespaces)
        self.condition = trimmed.isEmpty ? "clear" : trimmed
        startedAt = now
        estimates.removeAll()
    }

    func cancel() { expected = nil; estimates.removeAll() }

    func clearResults() { results.removeAll() }

    func progress(now: Int64) -> Double {
        guard running else { return 0 }
        return min(1, max(0, Double(now - startedAt) / Double(durationMillis)))
    }

    /// Feed one window; returns the result when the test has just finished.
    func add(_ estimate: ZoneEstimate, now: Int64) -> ZoneTestResult? {
        guard let zone = expected else { return nil }
        if estimate.timestampMillis >= startedAt { estimates.append(estimate) }
        guard now - startedAt >= durationMillis else { return nil }
        let result = score(zone)
        results.append(result)
        expected = nil
        return result
    }

    private func score(_ zone: String) -> ZoneTestResult {
        let correct = estimates.filter { $0.status == .confirmed && $0.zoneId == zone }
        let own = estimates.compactMap { e in e.ranking.first { $0.zoneId == zone }?.rssi }
        let margins: [Int] = estimates.compactMap { e in
            guard let o = e.ranking.first(where: { $0.zoneId == zone }) else { return nil }
            return o.rssi - (e.ranking.first { $0.zoneId != zone }?.rssi ?? -100)
        }
        var answers: [String: Int] = [:]
        for e in estimates {
            let answer: String
            switch e.status {
            case .confirmed: answer = e.zoneId ?? Self.uncertain
            case .noSignal, .unavailable: answer = Self.noSignal
            default: answer = Self.uncertain
            }
            answers[answer, default: 0] += 1
        }
        let medianMargin = Self.median(margins)
        let accuracy = estimates.isEmpty ? 0 : Double(correct.count) / Double(estimates.count)
        return ZoneTestResult(
            number: results.count + 1, expectedZone: zone, condition: condition, startedAtMillis: startedAt,
            windows: estimates.count, correctWindows: correct.count,
            firstCorrectAfterMillis: correct.first.map { $0.timestampMillis - startedAt },
            medianOwnRssi: Self.median(own), medianMarginDb: medianMargin, answers: answers,
            passed: !estimates.isEmpty && accuracy >= passAccuracy && (medianMargin ?? .min) >= passMarginDb)
    }

    static func csv(_ results: [ZoneTestResult]) -> String {
        var lines = [csvHeader]
        for r in results {
            let answers = r.answers.sorted { $0.value > $1.value }.map { "\($0.key)=\($0.value)" }.joined(separator: " ")
            let first = r.firstCorrectAfterMillis.map {
                String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), Double($0) / 1000)
            } ?? ""
            lines.append([
                "\(r.number)", r.expectedZone, quote(r.condition), "\(r.startedAtMillis)", "\(r.windows)",
                "\(r.correctWindows)", "\(r.accuracyPercent)", first, r.medianOwnRssi.map(String.init) ?? "",
                r.medianMarginDb.map(String.init) ?? "", quote(answers), r.passed ? "PASS" : "FAIL",
            ].joined(separator: ","))
        }
        return lines.joined(separator: "\n") + "\n"
    }

    /// Correct windows / all windows over every run, in percent.
    static func overallAccuracy(_ results: [ZoneTestResult]) -> Int {
        let windows = results.reduce(0) { $0 + $1.windows }
        return windows == 0 ? 0 : Int((Double(results.reduce(0) { $0 + $1.correctWindows }) * 100 / Double(windows)).rounded())
    }

    private static func median(_ values: [Int]) -> Int? {
        guard !values.isEmpty else { return nil }
        let sorted = values.sorted()
        let mid = sorted.count / 2
        return sorted.count % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2
    }

    private static func quote(_ value: String) -> String {
        guard value.contains(where: { $0 == "," || $0 == "\"" || $0 == "\n" }) else { return value }
        return "\"" + value.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }
}
