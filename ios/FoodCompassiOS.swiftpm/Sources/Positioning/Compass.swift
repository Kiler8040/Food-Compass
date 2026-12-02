import CoreLocation
import Foundation
import Observation

/**
 * Phone heading from Core Location (magnetometer + gyroscope, filtered by iOS). Same idea as the
 * Android app's Compass.kt: the 3D view turns with the phone once the compass is aligned with the
 * store map.
 */
@MainActor
@Observable
final class Compass: NSObject, CLLocationManagerDelegate {
    /// Where the top of the phone points, clockwise from magnetic north, in radians.
    private(set) var azimuth: Double?
    /// False while iOS reports an inaccurate heading (move the phone in a figure 8).
    private(set) var reliable = true

    @ObservationIgnored private let manager = CLLocationManager()

    var available: Bool { CLLocationManager.headingAvailable() }

    override init() {
        super.init()
        manager.delegate = self
        manager.headingFilter = 1 // degrees
        manager.headingOrientation = .portrait
    }

    func start() { if available { manager.startUpdatingHeading() } }

    func stop() {
        manager.stopUpdatingHeading()
        azimuth = nil
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
        let degrees = newHeading.magneticHeading
        let accuracy = newHeading.headingAccuracy
        MainActor.assumeIsolated {
            guard accuracy >= 0 else { reliable = false; return }
            reliable = accuracy <= 25
            azimuth = degrees * .pi / 180
        }
    }

    nonisolated func locationManagerShouldDisplayHeadingCalibration(_ manager: CLLocationManager) -> Bool { true }
}

/**
 * Links compass directions to the store map. The map's y axis does not point north, so one
 * calibration per store is needed: the customer faces along the blue route line (a known map
 * direction) and the difference is stored on the phone. Map headings use atan2(dy, dx) with y
 * towards the front of the store, which turns clockwise on screen – like a compass.
 */
enum CompassCalibration {
    private static func key(_ storeId: Int) -> String { "compass_offset_store_\(storeId)" }

    static func offset(for storeId: Int) -> Double? {
        UserDefaults.standard.object(forKey: key(storeId)) as? Double
    }

    /// The phone points at [azimuth] while the customer faces map direction [mapHeading].
    @discardableResult
    static func calibrate(storeId: Int, azimuth: Double, mapHeading: Double) -> Double {
        let offset = RoutePolyline.normalize(mapHeading - azimuth)
        UserDefaults.standard.set(offset, forKey: key(storeId))
        return offset
    }

    static func mapHeading(azimuth: Double, offset: Double) -> Double { RoutePolyline.normalize(azimuth + offset) }
}
