import CoreLocation
import Foundation

enum ScannerAvailability: Equatable {
    case ready, bluetoothOff, unsupported, missingPermission, starting
}

/// Source of beacon readings: the iPhone's beacon ranging or a simulation for demos.
@MainActor
protocol BeaconScanner: AnyObject {
    var availability: ScannerAvailability { get }
    /// Starts delivering readings to [onReading] on the main thread.
    func start(onReading: @escaping (BeaconReading) -> Void)
    func stop()
}

/**
 * Ranges the Food Compass iBeacons (DFRobot TEL0168) with Core Location. iOS hides iBeacon
 * advertisements from plain Bluetooth scanning, so ranging by UUID is the only way on iPhone.
 * iOS delivers one averaged RSSI per beacon per second, which feeds the same ZoneEstimator.
 */
@MainActor
final class BleBeaconScanner: NSObject, BeaconScanner, CLLocationManagerDelegate {
    private let uuid: UUID?
    private let manager = CLLocationManager()
    private var onReading: ((BeaconReading) -> Void)?
    private var wantsScan = false
    private var constraint: CLBeaconIdentityConstraint?
    /// Called when the permission changes.
    var onAvailabilityChange: (() -> Void)?

    init(uuid: String?) {
        self.uuid = uuid.flatMap(UUID.init(uuidString:))
        super.init()
        manager.delegate = self
    }

    var availability: ScannerAvailability {
        guard CLLocationManager.isRangingAvailable(), uuid != nil else { return .unsupported }
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: return .ready
        case .denied, .restricted: return .missingPermission
        default: return .starting
        }
    }

    /// Asks for location permission (needed for beacon ranging) without ranging yet.
    func prepare() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    }

    func start(onReading: @escaping (BeaconReading) -> Void) {
        self.onReading = onReading
        wantsScan = true
        prepare()
        startIfPossible()
    }

    func stop() {
        wantsScan = false
        onReading = nil
        if let constraint { manager.stopRangingBeacons(satisfying: constraint) }
        constraint = nil
    }

    private func startIfPossible() {
        guard wantsScan, constraint == nil, availability == .ready, let uuid else { return }
        let c = CLBeaconIdentityConstraint(uuid: uuid)
        constraint = c
        manager.startRangingBeacons(satisfying: c)
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        MainActor.assumeIsolated {
            startIfPossible()
            onAvailabilityChange?()
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didRange beacons: [CLBeacon],
                                     satisfying beaconConstraint: CLBeaconIdentityConstraint) {
        let now = nowMillis()
        let readings = beacons.filter { $0.rssi < 0 }.map {
            BeaconReading(uuid: $0.uuid.uuidString, major: $0.major.intValue, minor: $0.minor.intValue,
                          rssi: $0.rssi, timestampMillis: now)
        }
        MainActor.assumeIsolated { readings.forEach { onReading?($0) } }
    }
}

/**
 * Simulated beacons for development and demos without hardware (supports development, does NOT
 * validate real BLE performance). RSSI follows the log-distance path-loss model with noise, so
 * the real [ZoneEstimator] logic (median, margin, hysteresis) is exercised.
 */
@MainActor
final class SimulatedBeaconScanner: BeaconScanner {
    private static let txPowerAt1m = -59.0, pathLossExponent = 3.0, noiseDb = 2.5
    private let store: Store
    private var timer: Timer?
    var position: (Double, Double)

    init(store: Store) {
        self.store = store
        let entrance = store.pointsById[store.entrancePointId]
        position = (entrance?.x ?? 0, entrance?.y ?? 0)
    }

    var availability: ScannerAvailability { .ready }

    func start(onReading: @escaping (BeaconReading) -> Void) {
        stop()
        timer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                let (x, y) = self.position
                for beacon in self.store.beacons {
                    guard let point = self.store.pointsById[beacon.pointId] else { continue }
                    let distance = max(0.5, hypot2(point.x - x, point.y - y))
                    let rssi = Self.txPowerAt1m - 10 * Self.pathLossExponent * log10(distance) + Self.gaussian() * Self.noiseDb
                    onReading(BeaconReading(uuid: beacon.uuid, major: beacon.major, minor: beacon.minor,
                                            rssi: Int(rssi.rounded()), timestampMillis: nowMillis()))
                }
            }
        }
    }

    func stop() { timer?.invalidate(); timer = nil }

    private static func gaussian() -> Double {
        let u1 = Double.random(in: Double.ulpOfOne..<1), u2 = Double.random(in: 0..<1)
        return (-2 * log(u1)).squareRoot() * cos(2 * .pi * u2)
    }
}

/**
 * Runs the zone determination loop while the route is open: check Bluetooth → collect RSSI →
 * evaluate a window every [windowSeconds] → publish the zone + status → report it to the backend.
 */
@MainActor
@Observable
final class PositioningEngine {
    private(set) var state = ZoneEstimate(status: .noSignal, zoneId: nil)
    /// Why the app thinks the customer is in this zone (signal strength, lead, stability).
    private(set) var proof: ZoneProofResult?
    @ObservationIgnored private let zoneProof = ZoneProof()
    private(set) var simulate = false
    /// Called for every published estimate (the navigation model snaps the blue dot with it).
    @ObservationIgnored var onEstimate: ((ZoneEstimate) -> Void)?
    /// Called when the customer walks right past a real beacon (about 1 m); corrects the step tracking.
    @ObservationIgnored var onNearBeacon: ((BeaconPass) -> Void)?
    @ObservationIgnored private var proximity: BeaconProximity

    @ObservationIgnored private let store: Store
    @ObservationIgnored private let realScanner: BleBeaconScanner
    @ObservationIgnored private let simulatedScanner: SimulatedBeaconScanner
    @ObservationIgnored private let estimator: ZoneEstimator
    @ObservationIgnored private var windowTimer: Timer?
    @ObservationIgnored private var manualZone: String?
    @ObservationIgnored private var running = false
    private let windowSeconds: TimeInterval

    init(store: Store, windowSeconds: TimeInterval = 1) {
        self.store = store
        self.windowSeconds = windowSeconds
        realScanner = BleBeaconScanner(uuid: store.beacons.first?.uuid)
        simulatedScanner = SimulatedBeaconScanner(store: store)
        estimator = ZoneEstimator(beacons: store.beacons)
        proximity = BeaconProximity(beacons: store.beacons)
        realScanner.onAvailabilityChange = { [weak self] in
            guard let self, self.running, !self.simulate else { return }
            self.start(simulate: false)
        }
    }

    /// (Re)start scanning. Safe to call repeatedly.
    func start(simulate: Bool? = nil) {
        stop()
        running = true
        if let simulate, simulate != self.simulate { zoneProof.reset() }
        if let simulate { self.simulate = simulate }
        let scanner: BeaconScanner = self.simulate ? simulatedScanner : realScanner
        if !self.simulate { realScanner.prepare() }

        let availability = scanner.availability
        if availability != .ready && availability != .starting {
            publish(ZoneEstimate(
                status: manualZone != nil ? .manual : .unavailable,
                zoneId: manualZone ?? estimator.lastConfirmedZone,
                timestampMillis: nowMillis(),
                reason: {
                    switch availability {
                    case .bluetoothOff: return "Bluetooth is off"
                    case .unsupported: return "This iPhone cannot range beacons"
                    case .missingPermission: return "Location access is not allowed for Food Compass"
                    default: return nil
                    }
                }()))
            return
        }
        scanner.start { [weak self] reading in
            guard let self else { return }
            self.estimator.add(reading)
            // Only real beacons correct the dot; the simulation follows the dot itself.
            if !self.simulate, let pass = self.proximity.add(reading) { self.onNearBeacon?(pass) }
        }
        windowTimer = Timer.scheduledTimer(withTimeInterval: windowSeconds, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.onWindow(self.estimator.evaluate(now: nowMillis()))
            }
        }
    }

    func stop() {
        running = false
        proximity.reset()
        windowTimer?.invalidate(); windowTimer = nil
        realScanner.stop()
        simulatedScanner.stop()
    }

    /// Customer clicked a zone on the map (status Manual).
    func pickZoneManually(_ zoneId: String) {
        manualZone = zoneId
        estimator.overrideZone(zoneId)
        publish(ZoneEstimate(status: .manual, zoneId: zoneId, timestampMillis: nowMillis()))
    }

    /// Move the simulated customer (only used while simulating).
    func setSimulatedPosition(_ x: Double, _ y: Double) { simulatedScanner.position = (x, y) }

    private func onWindow(_ estimate: ZoneEstimate) {
        // A manual pick stays until automatic detection confirms a zone again.
        var result = estimate
        if manualZone != nil && estimate.status != .confirmed {
            result.status = .manual
            result.zoneId = manualZone
        } else if estimate.status == .confirmed {
            manualZone = nil
        }
        publish(result)
    }

    private func publish(_ estimate: ZoneEstimate) {
        state = estimate
        proof = zoneProof.add(estimate)
        onEstimate?(estimate)
        ZoneReporter.report(storeId: store.id, estimate: estimate)
    }
}
