import CoreMotion
import Foundation

/**
 * Step detection from the accelerometer, same algorithm as the Android app (StepDetector.kt).
 * Core Motion's pedometer needs the "Motion & Fitness" permission and reports steps in batches
 * with a delay, so the steps are detected here from the raw acceleration instead:
 *  1. the size of the acceleration minus a slowly following baseline (gravity) = the bounce of
 *     the body at every step, smoothed a little;
 *  2. a step is a rise above [highThreshold] after a dip below [lowThreshold], at least
 *     [minStepMillis] after the previous step (no double counting);
 *  3. a single bump (picking up a product, turning the phone) is not walking: the first step is
 *     only counted once a second step follows within [maxStepMillis].
 */
struct StepDetectionAlgorithm {
    private let highThreshold: Double
    private let lowThreshold: Double
    private let minStepMillis: Int64
    private let maxStepMillis: Int64
    private var baseline = Double.nan
    private var smoothed = 0.0
    private var armed = false
    private var lastStepAt = Int64.min / 2
    private var walking = false

    init(highThreshold: Double = 1.0, lowThreshold: Double = -0.5, minStepMillis: Int64 = 300, maxStepMillis: Int64 = 2_000) {
        self.highThreshold = highThreshold; self.lowThreshold = lowThreshold
        self.minStepMillis = minStepMillis; self.maxStepMillis = maxStepMillis
    }

    /// One accelerometer sample in m/s² (any orientation). Returns how many steps it completes (0–2).
    mutating func onSample(timestampMillis: Int64, ax: Double, ay: Double, az: Double) -> Int {
        let magnitude = (ax * ax + ay * ay + az * az).squareRoot()
        baseline = baseline.isNaN ? magnitude : baseline + (magnitude - baseline) * 0.02
        smoothed += (magnitude - baseline - smoothed) * 0.35
        if smoothed < lowThreshold { armed = true }
        guard armed, smoothed >= highThreshold else { return 0 }
        let sinceLast = timestampMillis - lastStepAt
        guard sinceLast >= minStepMillis else { return 0 }
        armed = false
        lastStepAt = timestampMillis
        if sinceLast <= maxStepMillis {
            if walking { return 1 }
            walking = true
            return 2 // the held first step + this one
        }
        walking = false // first step after standing still: wait for a second one
        return 0
    }
}

/// Reads the accelerometer (50 per second) while started and calls [onStep] for every step.
@MainActor
final class StepDetector {
    private let motion = CMMotionManager()
    private var algorithm = StepDetectionAlgorithm()

    var available: Bool { motion.isAccelerometerAvailable }

    func start(onStep: @escaping () -> Void) {
        guard available, !motion.isAccelerometerActive else { return }
        algorithm = StepDetectionAlgorithm()
        motion.accelerometerUpdateInterval = 1.0 / 50
        motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            MainActor.assumeIsolated {
                guard let self, let a = data?.acceleration else { return }
                // Core Motion reports in g; the algorithm works in m/s² like Android.
                let g = 9.81
                let steps = self.algorithm.onSample(timestampMillis: Int64(data!.timestamp * 1000),
                                                    ax: a.x * g, ay: a.y * g, az: a.z * g)
                for _ in 0..<steps { onStep() }
            }
        }
    }

    func stop() { motion.stopAccelerometerUpdates() }
}
