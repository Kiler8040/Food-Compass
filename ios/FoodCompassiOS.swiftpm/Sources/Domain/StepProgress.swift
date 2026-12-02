import Foundation

/**
 * Real movement along the current leg (pedestrian dead reckoning). Same logic as the Android
 * app's StepProgress.kt.
 *
 * The beacons alone only tell the zone. Between beacons, the customer's own steps move the dot:
 *  - every detected step moves the dot [stepLength] metres along the route, but only when the
 *    phone points along the route (within 60°); pointing back moves it back, sideways not at all;
 *  - without a compass every step counts as a step forward on the route;
 *  - the dot never leaves the walkways: it can only be on the route line;
 *  - when the customer passes close to a beacon, the dot is put at that beacon ([onFix]), which
 *    removes the drift of the step counting. The distance walked between two such fixes is used
 *    to learn the customer's own step length.
 * Leaving the route is still detected by the zone (the route is then recalculated).
 */
struct StepProgress {
    static let defaultStepMetres = 0.65
    static let minStepMetres = 0.35
    static let maxStepMetres = 0.95
    static let minStepsToLearn = 3
    static let learnRate = 0.3
    /// A beacon further than this from the route is not used to correct the dot.
    static let maxFixOffset = 1.5
    static let lookAheadMetres = 0.8

    /// Metres per step; learned from the beacon fixes.
    private(set) var stepLength = StepProgress.defaultStepMetres

    private var stepsSinceFix = 0
    private var allForwardSinceFix = true
    private var progressAtFix: Double?

    init(stepLength: Double = StepProgress.defaultStepMetres) { self.stepLength = stepLength }

    /// One detected step. [heading] is where the phone points on the map, or nil without a compass.
    mutating func onStep(progress: Double, leg: RoutePolyline, heading: Double?) -> Double {
        guard leg.length > 0 else { return progress }
        let factor = heading.map { directionFactor(progress: progress, leg: leg, heading: $0) } ?? 1
        stepsSinceFix += 1
        if factor <= 0 { allForwardSinceFix = false }
        return (progress + factor * stepLength).clamped(0, leg.length)
    }

    /// The customer was next to (x, y), e.g. a beacon. Returns the new progress, or nil when it is
    /// more than [maxOffset] metres from the leg. The pass is detected a little late: [stepsAfter]
    /// steps that moved the dot [advanceAfter] metres came after it, so they are added on top of the
    /// point (the dot is not pulled back) and count for the next fix. With [learn] the step length
    /// is updated from the steps between the previous fix and this one.
    mutating func onFix(leg: RoutePolyline, x: Double, y: Double,
                        maxOffset: Double = StepProgress.maxFixOffset, learn: Bool = true,
                        stepsAfter: Int = 0, advanceAfter: Double = 0) -> Double? {
        let (along, offset) = leg.project(x, y)
        guard offset <= maxOffset else { return nil }
        let after = min(max(stepsAfter, 0), stepsSinceFix)
        let stepsBefore = stepsSinceFix - after
        if learn, let from = progressAtFix, allForwardSinceFix, stepsBefore >= Self.minStepsToLearn {
            let measured = abs(along - from) / Double(stepsBefore)
            if measured >= Self.minStepMetres && measured <= Self.maxStepMetres {
                stepLength = stepLength * (1 - Self.learnRate) + measured * Self.learnRate
            }
        }
        if learn { progressAtFix = along }
        stepsSinceFix = after
        allForwardSinceFix = true
        return (along + advanceAfter).clamped(0, leg.length)
    }

    /// A new leg starts where the customer stands: earlier fixes belong to the old leg.
    mutating func onNewLeg() {
        progressAtFix = nil
        stepsSinceFix = 0
        allForwardSinceFix = true
    }

    /// +1 walking along the route, −1 walking back, 0 sideways. The route direction is taken both
    /// here and a little ahead, so a customer who already turns into the next aisle keeps moving.
    private func directionFactor(progress: Double, leg: RoutePolyline, heading: Double) -> Double {
        let here = leg.headingAt(progress).map { cos(RoutePolyline.normalize(heading - $0)) } ?? -1
        let ahead = leg.headingAt(min(progress + Self.lookAheadMetres, leg.length))
            .map { cos(RoutePolyline.normalize(heading - $0)) } ?? -1
        let c = max(here, ahead)
        if c >= 0.5 { return 1 }
        if c <= -0.5 { return -1 }
        return 0
    }
}
