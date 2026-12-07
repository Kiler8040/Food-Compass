import Foundation

/// One advertisement received from a beacon.
struct BeaconReading: Sendable {
    let uuid: String
    let major: Int
    let minor: Int
    let rssi: Int
    let timestampMillis: Int64
    /// "Measured power" the beacon advertises (expected RSSI at 1 m), if known.
    var txPower: Int? = nil
}

func nowMillis() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

/// The five outcomes of the zone determination loop (BLE Zone Detection design, flowchart).
enum PositioningStatus: String, Sendable {
    /// Strong, clear and stable signal: zone is known.
    case confirmed = "CONFIRMED"
    /// Beacons heard, but not clear enough – keep the last confirmed zone and offer a manual pick.
    case uncertain = "UNCERTAIN"
    /// No (strong enough) beacon heard.
    case noSignal = "NO_SIGNAL"
    /// The customer picked the zone by hand.
    case manual = "MANUAL"
    /// "Blocked" in the design: Bluetooth off, unsupported or not allowed – manual pick only.
    case unavailable = "UNAVAILABLE"
}

struct ZoneEstimate: Equatable, Sendable {
    var status: PositioningStatus
    /// Zone to navigate from: confirmed/manual zone, or the last confirmed one while uncertain.
    var zoneId: String?
    var strongestRssi: Int? = nil
    /// dB lead of the strongest zone over the next one.
    var marginDb: Int? = nil
    var timestampMillis: Int64 = 0
    var reason: String? = nil
    /// Two zones that stayed almost equally strong for [windowsToConfirm] windows in a row: the
    /// customer is between their beacons (e.g. in the pickup row between two zones).
    var between: Set<String>? = nil
    /// Every zone heard in this window, strongest first (median RSSI of its beacon): the evidence
    /// behind the decision, which ZoneProof turns into "why the app thinks you are here".
    var ranking: [ZoneSignal] = []
}

/// Median RSSI of one zone's beacon in one window.
struct ZoneSignal: Equatable, Sendable {
    let zoneId: String
    let rssi: Int
}

/// Parses Apple iBeacon manufacturer data (company id 0x004C), the format of the TEL0168 beacons.
enum IBeaconParser {
    static let appleCompanyId = 0x004C

    struct IBeacon { let uuid: String; let major: Int; let minor: Int; let txPower: Int }

    /// [bytes] are the manufacturer-specific bytes AFTER the 2-byte company id:
    /// [0]=0x02 [1]=0x15 [2..17]=UUID [18..19]=major [20..21]=minor [22]=measured power
    static func parse(_ bytes: [UInt8]) -> IBeacon? {
        guard bytes.count >= 23, bytes[0] == 0x02, bytes[1] == 0x15 else { return nil }
        let hex = bytes[2..<18].map { String(format: "%02X", $0) }.joined()
        func part(_ a: Int, _ b: Int) -> String {
            String(hex[hex.index(hex.startIndex, offsetBy: a)..<hex.index(hex.startIndex, offsetBy: b)])
        }
        let uuid = "\(part(0, 8))-\(part(8, 12))-\(part(12, 16))-\(part(16, 20))-\(part(20, 32))"
        let major = Int(bytes[18]) << 8 | Int(bytes[19])
        let minor = Int(bytes[20]) << 8 | Int(bytes[21])
        let txPower = Int(Int8(bitPattern: bytes[22]))
        return IBeacon(uuid: uuid, major: major, minor: minor, txPower: txPower)
    }

    /// Full CoreBluetooth manufacturer data (company id little-endian first).
    static func parseManufacturerData(_ data: Data) -> IBeacon? {
        let bytes = [UInt8](data)
        guard bytes.count >= 25, Int(bytes[0]) | Int(bytes[1]) << 8 == appleCompanyId else { return nil }
        return parse(Array(bytes[2...]))
    }
}

/**
 * Pure zone estimator. Every [evaluate] call is one window:
 *  1. median of the last [samplesPerBeacon] RSSI readings per beacon;
 *  2. the strongest zone must be strong enough ([minRssi]),
 *  3. lead the next zone by [minMarginDb],
 *  4. and win [windowsToConfirm] windows in a row (hysteresis – no flipping at zone borders).
 * A failed check gives NO_SIGNAL or UNCERTAIN instead of a guess; the last confirmed zone is kept.
 * Thresholds: above −90 dBm (design document, section 4.2) and ≥ 4 dB ahead of the next zone.
 * Same faster values as the Android app since 24 Nov 2026 (median of 3, readings kept 3 s,
 * 1-second windows): a zone change should be confirmed after about 1–2.5 s instead of 3–7 s.
 */
final class ZoneEstimator {
    private static let noiseFloor = -100
    private let samplesPerBeacon: Int
    private let minRssi: Int
    private let minMarginDb: Int
    private let windowsToConfirm: Int
    private let maxReadingAgeMillis: Int64
    private let zoneByBeacon: [String: String]
    private var readings: [String: [BeaconReading]] = [:]

    private(set) var confirmedZone: String?
    private var candidateZone: String?
    private var candidateWins = 0
    private var tiedPair: Set<String>?
    private var tiedWins = 0

    init(beacons: [Beacon], samplesPerBeacon: Int = 3, minRssi: Int = -90, minMarginDb: Int = 4,
         windowsToConfirm: Int = 2, maxReadingAgeMillis: Int64 = 3_000) {
        zoneByBeacon = Dictionary(beacons.map { ($0.key, $0.zoneId) }, uniquingKeysWith: { a, _ in a })
        self.samplesPerBeacon = samplesPerBeacon
        self.minRssi = minRssi
        self.minMarginDb = minMarginDb
        self.windowsToConfirm = windowsToConfirm
        self.maxReadingAgeMillis = maxReadingAgeMillis
    }

    var lastConfirmedZone: String? { confirmedZone }

    /// Feed one reading. Readings from unknown beacons (other stores, other devices) are ignored.
    func add(_ reading: BeaconReading) {
        let key = beaconKey(reading.uuid, reading.major, reading.minor)
        guard zoneByBeacon[key] != nil else { return }
        var buffer = readings[key] ?? []
        buffer.append(reading)
        if buffer.count > samplesPerBeacon { buffer.removeFirst(buffer.count - samplesPerBeacon) }
        readings[key] = buffer
    }

    private var lastRanking: [ZoneSignal] = []

    /// Close the current window and decide.
    func evaluate(now: Int64) -> ZoneEstimate {
        var estimate = decide(now: now)
        estimate.ranking = lastRanking
        return estimate
    }

    private func decide(now: Int64) -> ZoneEstimate {
        // Drop old readings: a beacon we walked away from must not keep winning.
        for key in readings.keys { readings[key]?.removeAll { now - $0.timestampMillis > maxReadingAgeMillis } }

        var zoneStrength: [String: Int] = [:]
        for (key, buffer) in readings where !buffer.isEmpty {
            let zone = zoneByBeacon[key]!
            zoneStrength[zone] = max(zoneStrength[zone] ?? .min, median(buffer.map(\.rssi)))
        }
        let ranked = zoneStrength.sorted { $0.value > $1.value || ($0.value == $1.value && $0.key < $1.key) }
        lastRanking = ranked.map { ZoneSignal(zoneId: $0.key, rssi: $0.value) }
        let strongest = ranked.first
        let margin = strongest.map { s in ranked.count > 1 ? s.value - ranked[1].value : s.value - Self.noiseFloor }

        guard let strongest, strongest.value >= minRssi else {
            resetCandidate()
            resetTie()
            return ZoneEstimate(status: .noSignal, zoneId: confirmedZone, strongestRssi: strongest?.value, timestampMillis: now,
                                reason: strongest == nil ? "No beacon heard" : "Signal too weak (\(strongest!.value) dBm)")
        }
        if let margin, margin < minMarginDb {
            resetCandidate()
            let pair: Set<String>? = ranked.count > 1 ? [strongest.key, ranked[1].key] : nil
            if let pair, pair == tiedPair { tiedWins += 1 } else { tiedPair = pair; tiedWins = pair == nil ? 0 : 1 }
            return ZoneEstimate(status: .uncertain, zoneId: confirmedZone, strongestRssi: strongest.value, marginDb: margin,
                                timestampMillis: now, reason: "Two zones are almost equally strong",
                                between: tiedWins >= windowsToConfirm ? tiedPair : nil)
        }
        resetTie()
        if strongest.key == confirmedZone {
            resetCandidate()
        } else {
            if strongest.key == candidateZone { candidateWins += 1 } else { candidateZone = strongest.key; candidateWins = 1 }
            if candidateWins >= windowsToConfirm {
                confirmedZone = strongest.key
                resetCandidate()
            } else {
                // "Keep the previous zone – new zone waits one more window"
                return ZoneEstimate(status: confirmedZone != nil ? .confirmed : .uncertain, zoneId: confirmedZone,
                                    strongestRssi: strongest.value, marginDb: margin, timestampMillis: now,
                                    reason: "Waiting for a stable signal")
            }
        }
        return ZoneEstimate(status: .confirmed, zoneId: confirmedZone, strongestRssi: strongest.value, marginDb: margin, timestampMillis: now)
    }

    /// A manual pick also becomes the reference for hysteresis.
    func overrideZone(_ zoneId: String) { confirmedZone = zoneId; resetCandidate() }

    func reset() { readings.removeAll(); confirmedZone = nil; resetCandidate(); resetTie() }

    private func resetCandidate() { candidateZone = nil; candidateWins = 0 }
    private func resetTie() { tiedPair = nil; tiedWins = 0 }

    private func median(_ values: [Int]) -> Int {
        let sorted = values.sorted()
        let mid = sorted.count / 2
        return sorted.count % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2
    }
}
