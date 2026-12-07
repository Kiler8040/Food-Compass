import Foundation

/// How sure the app is that the customer is in the zone it shows (same rules as Android ZoneProof.kt).
enum ProofLevel: String, Sendable {
    /// Own beacon clearly strongest (≥ 8 dB) in most recent windows.
    case strong
    /// Own beacon strongest by the normal margin in more than half of the recent windows.
    case likely
    /// A zone is shown, but the signals do not back it up well (between two zones, weak or old).
    case weak
    /// The customer picked the zone by hand: nothing was measured.
    case manual
    /// No zone: no store beacon heard, Bluetooth off or no permission.
    case none

    var label: String {
        switch self {
        case .strong: "Proven by beacons"
        case .likely: "Likely"
        case .weak: "Not sure"
        case .manual: "Picked by you"
        case .none: "No signal"
        }
    }
}

/// The evidence for one zone decision, in numbers the customer can check on screen.
struct ZoneProofResult: Equatable, Sendable {
    let zoneId: String?
    let level: ProofLevel
    /// Median RSSI of the shown zone's beacon in the latest window; nil if it was not heard.
    let ownRssi: Int?
    let runnerUpZone: String?
    let runnerUpRssi: Int?
    /// dB lead of the shown zone over the next zone (negative: another zone is stronger now).
    let marginDb: Int?
    /// Recent windows in which the shown zone was the strongest one.
    let agreeingWindows: Int
    let windows: Int
    /// Rough distance to the zone's beacon (log-distance model); only a hint, never used to decide.
    let distanceMetres: Double?
    let ranking: [ZoneSignal]

    var agreementPercent: Int { windows == 0 ? 0 : Int((Double(agreeingWindows) * 100 / Double(windows)).rounded()) }

    /// One sentence for the customer; [zoneName] turns a zone id into its name.
    func summary(_ zoneName: (String) -> String) -> String {
        let here = zoneId.map(zoneName) ?? "-"
        switch level {
        case .strong, .likely:
            let lead = runnerUpZone.map { "\(marginDb ?? 0) dB stronger than \(zoneName($0))" } ?? "the only one heard"
            return "\(level == .strong ? "Proven" : "Likely"): the \(here) beacon is \(lead), in \(agreeingWindows) of the last \(windows) seconds."
        case .weak:
            if ownRssi == nil {
                return "Not sure: the \(here) beacon is not heard right now. Walk a few steps or tap your zone on the map."
            }
            if let other = runnerUpZone, (marginDb ?? 0) < 0 {
                return "Not sure: \(zoneName(other)) is stronger right now – you may be walking into it."
            }
            if let other = runnerUpZone {
                return "Not sure: \(here) and \(zoneName(other)) are almost equally strong – you are probably between them."
            }
            return "Not sure yet: the signal is not stable. Stand still for a few seconds."
        case .manual:
            return "You picked \(here) yourself – this is not measured."
        case .none:
            return "No store beacon heard. Check Bluetooth, or tap your zone on the map."
        }
    }
}

/**
 * Turns the stream of ZoneEstimates (one per 1 s window) into proof that the customer is in the
 * zone the app shows: strength of the zone's own beacon, its dB lead over the next zone, and in
 * how many of the last 10 windows it was the strongest. Same thresholds as Android ZoneProof.kt.
 */
final class ZoneProof {
    let strongMarginDb: Int
    let likelyMarginDb: Int
    private let historySize: Int
    private let strongRssi: Int
    private let minRssi: Int
    private let strongAgreement: Double
    private let likelyAgreement: Double
    private let minWindowsForStrong: Int
    private let measuredPowerAt1m: Int
    private let pathLossExponent: Double
    private static let noiseFloor = -100

    /// Strongest zone per recent window (nil = nothing loud enough).
    private var history: [String?] = []

    init(historySize: Int = 10, strongMarginDb: Int = 8, likelyMarginDb: Int = 4, strongRssi: Int = -80,
         minRssi: Int = -90, strongAgreement: Double = 0.8, likelyAgreement: Double = 0.6,
         minWindowsForStrong: Int = 5, measuredPowerAt1m: Int = -59, pathLossExponent: Double = 2.0) {
        self.historySize = historySize
        self.strongMarginDb = strongMarginDb
        self.likelyMarginDb = likelyMarginDb
        self.strongRssi = strongRssi
        self.minRssi = minRssi
        self.strongAgreement = strongAgreement
        self.likelyAgreement = likelyAgreement
        self.minWindowsForStrong = minWindowsForStrong
        self.measuredPowerAt1m = measuredPowerAt1m
        self.pathLossExponent = pathLossExponent
    }

    func reset() { history.removeAll() }

    func add(_ estimate: ZoneEstimate) -> ZoneProofResult {
        let strongest = estimate.ranking.first.flatMap { $0.rssi >= minRssi ? $0.zoneId : nil }
        history.append(strongest)
        if history.count > historySize { history.removeFirst(history.count - historySize) }
        return evaluate(estimate)
    }

    private func evaluate(_ estimate: ZoneEstimate) -> ZoneProofResult {
        let zone = estimate.zoneId
        let ranking = estimate.ranking
        let own = zone.flatMap { z in ranking.first { $0.zoneId == z } }
        let other = ranking.first { $0.zoneId != zone }
        let margin = own.map { o in o.rssi - (other?.rssi ?? Self.noiseFloor) }
        let agreeing = zone.map { z in history.filter { $0 == z }.count } ?? 0
        let windows = history.count

        let level: ProofLevel
        if estimate.status == .manual {
            level = .manual
        } else if zone == nil || estimate.status == .unavailable {
            level = .none
        } else if let own, let margin {
            if margin >= strongMarginDb, own.rssi >= strongRssi, windows >= minWindowsForStrong,
               Double(agreeing) >= strongAgreement * Double(windows) {
                level = .strong
            } else if margin >= likelyMarginDb, Double(agreeing) >= likelyAgreement * Double(windows) {
                level = .likely
            } else {
                level = .weak
            }
        } else {
            level = .weak
        }
        return ZoneProofResult(zoneId: zone, level: level, ownRssi: own?.rssi, runnerUpZone: other?.zoneId,
                               runnerUpRssi: other?.rssi, marginDb: margin, agreeingWindows: agreeing, windows: windows,
                               distanceMetres: own.map { distance($0.rssi) }, ranking: ranking)
    }

    /// d = 10^((P1m − RSSI) / (10·n)), rounded to 0.1 m and kept between 0.1 and 30 m.
    func distance(_ rssi: Int) -> Double {
        let metres = pow(10, Double(measuredPowerAt1m - rssi) / (10 * pathLossExponent))
        return min(30, max(0.1, (metres * 10).rounded() / 10))
    }
}
