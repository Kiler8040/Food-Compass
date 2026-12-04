import Foundation

/// Turn types shown in the live navigation banner (relative to the walking direction).
enum ManeuverType {
    case depart, straight, slightLeft, left, sharpLeft, slightRight, right, sharpRight, uTurn, arrive
}

/// Side of the walking direction on which a shelf (or other target) lies.
enum TargetSide {
    case left, right, ahead
    var phrase: String {
        switch self {
        case .left: return "on your left"
        case .right: return "on your right"
        case .ahead: return "ahead of you"
        }
    }
}

/// One instruction of a walking leg.
struct Maneuver: Equatable {
    let type: ManeuverType
    /// Distance along the leg where the manoeuvre happens.
    let atMetres: Double
    let x: Double
    let y: Double
    /// Straight distance walked after it (until the next manoeuvre).
    let metresAfter: Double
    /// Zone the customer walks into after this manoeuvre, if it changes.
    let towardsZoneId: String?

    /// Spoken / banner text, e.g. "Turn left" or "Head straight towards Fresh Produce".
    func instruction(_ zoneName: String?) -> String {
        let towards = zoneName.map { " towards \($0)" } ?? ""
        switch type {
        case .depart: return "Head straight" + towards
        case .straight: return "Continue straight" + towards
        case .slightLeft: return "Keep left" + towards
        case .left: return "Turn left" + towards
        case .sharpLeft: return "Turn sharp left" + towards
        case .slightRight: return "Keep right" + towards
        case .right: return "Turn right" + towards
        case .sharpRight: return "Turn sharp right" + towards
        case .uTurn: return "Turn around" + towards
        case .arrive: return "Arrive"
        }
    }
}

/// "3 m" for the banner; below half a metre the manoeuvre is "now".
func walkingDistanceLabel(_ metres: Double) -> String {
    if metres < 0.5 { return "Now" }
    if metres < 10 {
        let half = (metres * 2).rounded() / 2
        return (half == half.rounded() ? String(Int(half)) : String(format: "%.1f", half)) + " m"
    }
    return "\(Int(metres.rounded())) m"
}

/**
 * A walking path as a polyline in store metres (x to the right, y towards the entrance/front).
 * Used to place the customer continuously on the route and to derive turn-by-turn instructions
 * relative to the walking direction ("turn left"), as in car navigation.
 */
struct RoutePolyline {
    static let straightLimit = 25.0

    let points: [MapPoint]
    private let cumulative: [Double]

    init(_ points: [MapPoint]) {
        self.points = points
        var acc = [Double](repeating: 0, count: points.count)
        for i in points.indices.dropFirst() {
            acc[i] = acc[i - 1] + hypot2(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        cumulative = acc
    }

    var length: Double { cumulative.last ?? 0 }

    /// Position at [distance] metres from the start (clamped to the path).
    func pointAt(_ distance: Double) -> (Double, Double) {
        guard let first = points.first else { return (0, 0) }
        if points.count == 1 || distance <= 0 { return (first.x, first.y) }
        if distance >= length { return (points.last!.x, points.last!.y) }
        let i = segmentIndex(distance)
        let a = points[i], b = points[i + 1]
        let segment = cumulative[i + 1] - cumulative[i]
        let t = segment <= 0 ? 0 : (distance - cumulative[i]) / segment
        return (a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    }

    /// Walking direction at [distance] in radians (atan2 of dy, dx), or nil for a zero-length path.
    func headingAt(_ distance: Double) -> Double? {
        guard length > 0 else { return nil }
        let d = distance.clamped(0, length - 0.001)
        var i = segmentIndex(d)
        while i < points.count - 2 && cumulative[i + 1] - cumulative[i] < 0.001 { i += 1 }
        let a = points[i], b = points[i + 1]
        return atan2(b.y - a.y, b.x - a.x)
    }

    /// Closest place on the path to (x, y): distance along the path from the start, and how far
    /// the point is from the path (metres).
    func project(_ x: Double, _ y: Double) -> (along: Double, offset: Double) {
        guard let first = points.first else { return (0, .infinity) }
        if points.count == 1 { return (0, hypot2(x - first.x, y - first.y)) }
        var bestAlong = 0.0, bestOffset = Double.infinity
        for i in 0..<(points.count - 1) {
            let a = points[i], b = points[i + 1]
            let dx = b.x - a.x, dy = b.y - a.y
            let len2 = dx * dx + dy * dy
            let t = len2 <= 0 ? 0 : (((x - a.x) * dx + (y - a.y) * dy) / len2).clamped(0, 1)
            let offset = hypot2(x - (a.x + dx * t), y - (a.y + dy * t))
            if offset < bestOffset - 0.001 {
                bestOffset = offset
                bestAlong = cumulative[i] + (cumulative[i + 1] - cumulative[i]) * t
            }
        }
        return (bestAlong, bestOffset)
    }

    /// The part of the path still ahead of someone at [distance], starting at their position.
    func remainingPoints(_ distance: Double) -> [(Double, Double)] {
        guard !points.isEmpty else { return [] }
        var result = [pointAt(distance)]
        for i in points.indices where cumulative[i] > distance + 0.001 { result.append((points[i].x, points[i].y)) }
        return result
    }

    private func segmentIndex(_ distance: Double) -> Int {
        var i = 0
        while i < points.count - 2 && cumulative[i + 1] <= distance { i += 1 }
        return i
    }

    /// Turn-by-turn: DEPART, one entry per real change of direction, then ARRIVE.
    func maneuvers() -> [Maneuver] {
        let clean = points.indices.filter { i in i == 0 || Self.distanceBetween(points[i - 1], points[i]) > 0.01 }
        if clean.count < 2 {
            guard let p = points.first else { return [] }
            return [Maneuver(type: .arrive, atMetres: 0, x: p.x, y: p.y, metresAfter: 0, towardsZoneId: nil)]
        }
        var corners: [Int] = []
        for k in 1..<(clean.count - 1) {
            let angle = Self.turnAngle(points[clean[k - 1]], points[clean[k]], points[clean[k + 1]])
            if abs(angle) >= Self.straightLimit { corners.append(clean[k]) }
        }
        var result: [Maneuver] = []
        let first = points[clean[0]]
        let firstEnd = corners.first ?? clean.last!
        result.append(Maneuver(type: .depart, atMetres: 0, x: first.x, y: first.y, metresAfter: cumulative[firstEnd],
                               towardsZoneId: points[firstEnd].zoneId != first.zoneId ? points[firstEnd].zoneId : nil))
        for (n, index) in corners.enumerated() {
            let k = clean.firstIndex(of: index)!
            let angle = Self.turnAngle(points[clean[k - 1]], points[index], points[clean[k + 1]])
            let nextIndex = corners[safe: n + 1] ?? clean.last!
            result.append(Maneuver(
                type: Self.classify(angle), atMetres: cumulative[index], x: points[index].x, y: points[index].y,
                metresAfter: cumulative[nextIndex] - cumulative[index],
                towardsZoneId: points[nextIndex].zoneId != points[index].zoneId ? points[nextIndex].zoneId : nil))
        }
        let last = points[clean.last!]
        result.append(Maneuver(type: .arrive, atMetres: length, x: last.x, y: last.y, metresAfter: 0, towardsZoneId: nil))
        return result
    }

    private static func distanceBetween(_ a: MapPoint, _ b: MapPoint) -> Double { hypot2(b.x - a.x, b.y - a.y) }

    /// Signed turn at b in degrees, positive = right turn (y points to the front of the store).
    static func turnAngle(_ a: MapPoint, _ b: MapPoint, _ c: MapPoint) -> Double {
        let h1 = atan2(b.y - a.y, b.x - a.x)
        let h2 = atan2(c.y - b.y, c.x - b.x)
        return normalize(h2 - h1) * 180 / .pi
    }

    static func classify(_ degrees: Double) -> ManeuverType {
        let a = abs(degrees)
        if a < straightLimit { return .straight }
        if a > 160 { return .uTurn }
        if degrees > 0 { return a < 60 ? .slightRight : (a <= 120 ? .right : .sharpRight) }
        return a < 60 ? .slightLeft : (a <= 120 ? .left : .sharpLeft)
    }

    /// Angle in (-π, π].
    static func normalize(_ radians: Double) -> Double {
        var a = radians
        while a <= -.pi { a += 2 * .pi }
        while a > .pi { a -= 2 * .pi }
        return a
    }

    /// Which side of someone at (x, y) walking in direction [heading] the point (tx, ty) is on.
    static func sideOf(_ x: Double, _ y: Double, heading: Double, _ tx: Double, _ ty: Double) -> TargetSide {
        let dx = tx - x, dy = ty - y
        if hypot2(dx, dy) < 0.01 { return .ahead }
        let degrees = normalize(atan2(dy, dx) - heading) * 180 / .pi
        if abs(degrees) < 35 { return .ahead }
        return degrees > 0 ? .right : .left
    }
}

/**
 * Turns a list of points into a short instruction such as
 * "Walk 9 m towards the back, then 6 m to the right" (relative to the map shown on screen).
 */
enum DirectionsBuilder {
    enum Heading: String {
        case back = "towards the back", front = "towards the front", left = "to the left", right = "to the right"
    }
    struct Leg { var heading: Heading; var metres: Double }

    static func legs(_ path: [MapPoint]) -> [Leg] {
        var legs: [Leg] = []
        for (a, b) in path.zipWithNext() {
            let dx = b.x - a.x, dy = b.y - a.y
            let length = hypot2(dx, dy)
            if length < 0.01 { continue }
            let heading: Heading = abs(dx) >= abs(dy) ? (dx > 0 ? .right : .left) : (dy < 0 ? .back : .front)
            if let last = legs.last, last.heading == heading {
                legs[legs.count - 1].metres += length
            } else {
                legs.append(Leg(heading: heading, metres: length))
            }
        }
        return legs
    }

    static func describe(_ path: [MapPoint]) -> String {
        let legs = legs(path)
        if legs.isEmpty { return "You are already here." }
        let parts = legs.map { "\(max(1, Int($0.metres.rounded()))) m \($0.heading.rawValue)" }
        if parts.count == 1 { return "Walk " + parts[0] }
        return "Walk " + parts.dropLast().joined(separator: ", ") + ", then " + parts.last!
    }
}

/**
 * Positioning rule, first version (design document, section 3.3): the phone only knows the
 * strongest beacon (= its zone). If that beacon's point is close to the current route (same zone)
 * the blue dot snaps to the nearest point ON the route; otherwise it snaps to the beacon point and
 * the route is recalculated from there. The dot is always on a stored point.
 * After a pick, onZoneChange keeps the dot at the shelf or moves it forward along the leg.
 */
enum PositionSnapper {
    static let snapDistanceMetres = 4.0
    /// A confirmed shelf ("Picked"/"Skip") is not given up for a beacon at most this far away:
    /// pickup rows sit between two beacons, so the neighbouring zone is often detected while the
    /// customer is still standing at the shelf.
    static let holdAtShelfMetres = 3.0
    struct Snap: Equatable { let pointId: Int; let snappedToRoute: Bool }

    /// A new zone was confirmed. Returns where the blue dot goes, or nil to keep it where it is:
    /// on the leg being walked → forward onto that leg (never a later leg, that would skip a stop);
    /// just confirmed a shelf next to that beacon → keep the shelf (boundary noise);
    /// otherwise → the beacon point, and the route is recalculated from there.
    static func onZoneChange(_ store: Store, currentPointId: Int, atConfirmedShelf: Bool,
                             beaconPointId: Int, legPath: [Int], zoneMap: ZoneMap? = nil) -> Snap? {
        guard let beacon = store.pointsById[beaconPointId] else { return nil }
        let onLeg = snap(store, beaconPointId: beaconPointId, routePath: legPath, zoneMap: zoneMap)
        if onLeg.snappedToRoute { return onLeg }
        if atConfirmedShelf, let current = store.pointsById[currentPointId],
           hypot2(current.x - beacon.x, current.y - beacon.y) <= holdAtShelfMetres { return nil }
        return onLeg
    }

    /// With a zone map, a route point also counts when it lies between this beacon and the next one.
    static func snap(_ store: Store, beaconPointId: Int, routePath: [Int], maxDistance: Double = snapDistanceMetres,
                     zoneMap: ZoneMap? = nil) -> Snap {
        guard let beacon = store.pointsById[beaconPointId] else { return Snap(pointId: beaconPointId, snappedToRoute: false) }
        // Only route points in the beacon's own zone: the dot must never jump into an aisle you are not in.
        guard let nearest = routePath.compactMap({ store.pointsById[$0] })
            .filter({ p in
                guard let zone = beacon.zoneId else { return true }
                return p.zoneId == zone || zoneMap?.fits(p.x, p.y, zone) == true
            })
            .min(by: { hypot2($0.x - beacon.x, $0.y - beacon.y) < hypot2($1.x - beacon.x, $1.y - beacon.y) })
        else { return Snap(pointId: beaconPointId, snappedToRoute: false) }
        let distance = hypot2(nearest.x - beacon.x, nearest.y - beacon.y)
        return distance <= maxDistance ? Snap(pointId: nearest.id, snappedToRoute: true) : Snap(pointId: beaconPointId, snappedToRoute: false)
    }
}
