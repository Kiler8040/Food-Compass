import Foundation

/// The customer walked past [beacon]. [atMillis] is the estimated moment they were next to it: the
/// decision uses the median of a few readings, so it is made a little after the pass.
struct BeaconPass: Sendable {
    let beacon: Beacon
    let atMillis: Int64
}

/**
 * Detects the moment the customer walks past a beacon. Same logic as the Android app's
 * BeaconProximity.kt. The zone logic (ZoneEstimator) answers "which zone"; this answers
 * "right next to beacon X", which is precise enough (about 1 m) to correct the step counting.
 *
 * A beacon counts as passed when the median of its last readings is at least [nearRssi] and
 * [leadDb] stronger than every other beacon. It fires once per pass: it is armed again only after
 * its signal dropped [releaseDb] below [nearRssi], or after it was not heard for a while.
 *
 * iOS delivers one averaged reading per beacon per second, so readings are kept a little longer
 * here (3 s) than on Android (2 s).
 * TEL0168 advertises −59 dBm at 1 m; −63 dBm is roughly 1–1.5 m in free space.
 * The pass time is the middle of the readings in the window, minus [sourceDelayMillis]: iOS
 * ranging already averages about 1 s of advertisements into every value it delivers.
 * TODO(smart industry): tune nearRssi and leadDb with the static test (1–4 m from a beacon).
 */
struct BeaconProximity {
    private let beaconByKey: [String: Beacon]
    private let nearRssi: Int
    private let leadDb: Int
    private let releaseDb: Int
    private let samplesPerBeacon: Int
    private let maxReadingAgeMillis: Int64
    private let sourceDelayMillis: Int64
    private var readings: [String: [BeaconReading]] = [:]
    private var disarmed: Set<String> = []

    init(beacons: [Beacon], nearRssi: Int = -63, leadDb: Int = 6, releaseDb: Int = 5,
         samplesPerBeacon: Int = 3, maxReadingAgeMillis: Int64 = 3_000, sourceDelayMillis: Int64 = 500) {
        beaconByKey = Dictionary(beacons.map { ($0.key, $0) }, uniquingKeysWith: { a, _ in a })
        self.nearRssi = nearRssi; self.leadDb = leadDb; self.releaseDb = releaseDb
        self.samplesPerBeacon = samplesPerBeacon; self.maxReadingAgeMillis = maxReadingAgeMillis
        self.sourceDelayMillis = sourceDelayMillis
    }

    /// Feed one reading; returns the pass when the customer is right next to the beacon (once per pass).
    mutating func add(_ reading: BeaconReading) -> BeaconPass? {
        let key = beaconKey(reading.uuid, reading.major, reading.minor)
        guard let beacon = beaconByKey[key] else { return nil }
        var buffer = readings[key] ?? []
        buffer.append(reading)
        if buffer.count > samplesPerBeacon { buffer.removeFirst(buffer.count - samplesPerBeacon) }
        readings[key] = buffer
        dropOld(now: reading.timestampMillis)

        guard let own = median(key) else { return nil }
        if disarmed.contains(key) {
            if own < nearRssi - releaseDb { disarmed.remove(key) }
            return nil
        }
        guard (readings[key]?.count ?? 0) >= 2, own >= nearRssi else { return nil }
        let strongestOther = readings.keys.filter { $0 != key }.compactMap { median($0) }.max()
        if let other = strongestOther, own - other < leadDb { return nil }
        disarmed.insert(key)
        // Middle of the readings in the window (in time) ≈ the moment the customer was closest.
        let window = readings[key] ?? []
        let middle = (window[(window.count - 1) / 2].timestampMillis + window[window.count / 2].timestampMillis) / 2
        return BeaconPass(beacon: beacon, atMillis: middle - sourceDelayMillis)
    }

    mutating func reset() {
        readings.removeAll()
        disarmed.removeAll()
    }

    private mutating func dropOld(now: Int64) {
        for key in Array(readings.keys) {
            let kept = readings[key]!.filter { now - $0.timestampMillis <= maxReadingAgeMillis }
            readings[key] = kept
            // Not heard for a while: the customer has left it, so the next pass counts again.
            if kept.isEmpty { disarmed.remove(key) }
        }
    }

    private func median(_ key: String) -> Int? {
        guard let values = readings[key]?.map(\.rssi).sorted(), !values.isEmpty else { return nil }
        let mid = values.count / 2
        return values.count % 2 == 1 ? values[mid] : (values[mid - 1] + values[mid]) / 2
    }
}
