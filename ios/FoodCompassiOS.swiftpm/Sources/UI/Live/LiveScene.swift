import Observation
import SwiftUI

/**
 * Virtual camera in store metres: x to the right, y towards the front of the store (as on the
 * 2D map), z up. [yaw] is the looking direction on the floor, [pitch] how far the camera looks
 * down (0 = horizon, π/2 = straight down).
 */
struct CameraPose {
    var x, y, z, yaw, pitch, fovDegrees: Double

    func lerp(_ to: CameraPose, _ t: Double) -> CameraPose {
        CameraPose(x: x + (to.x - x) * t, y: y + (to.y - y) * t, z: z + (to.z - z) * t,
                   yaw: yaw + angleDelta(yaw, to.yaw) * t, pitch: pitch + (to.pitch - pitch) * t,
                   fovDegrees: fovDegrees + (to.fovDegrees - fovDegrees) * t)
    }
}

/// Shortest signed difference between two angles.
func angleDelta(_ from: Double, _ to: Double) -> Double {
    var d = to - from
    while d > .pi { d -= 2 * .pi }
    while d < -.pi { d += 2 * .pi }
    return d
}

/// A point in camera space: x right, y up, z depth (forward).
struct CamPoint { let x, y, z: Double }

/// Perspective projection with near-plane clipping, enough for a small store drawn on a Canvas.
struct Projector {
    static let near = 0.08
    let width, height: Double
    private let rx, ry, fx, fy, fz, ux, uy, uz, cx, cy, cz, centerX, centerY: Double
    /// Pixels per metre at depth 1 m.
    let focal: Double

    init(_ pose: CameraPose, width: Double, height: Double, horizonFraction: Double = 0.5) {
        self.width = width; self.height = height
        rx = -sin(pose.yaw); ry = cos(pose.yaw)
        fx = cos(pose.pitch) * cos(pose.yaw); fy = cos(pose.pitch) * sin(pose.yaw); fz = -sin(pose.pitch)
        ux = sin(pose.pitch) * cos(pose.yaw); uy = sin(pose.pitch) * sin(pose.yaw); uz = cos(pose.pitch)
        cx = pose.x; cy = pose.y; cz = pose.z
        centerX = width / 2; centerY = height * horizonFraction
        focal = (width / 2) / tan(pose.fovDegrees / 2 * .pi / 180)
    }

    func toCamera(_ x: Double, _ y: Double, _ z: Double) -> CamPoint {
        let dx = x - cx, dy = y - cy, dz = z - cz
        return CamPoint(x: dx * rx + dy * ry, y: dx * ux + dy * uy + dz * uz, z: dx * fx + dy * fy + dz * fz)
    }

    func screen(_ c: CamPoint) -> CGPoint { CGPoint(x: centerX + focal * c.x / c.z, y: centerY - focal * c.y / c.z) }

    /// Screen position of a world point, or nil if it is behind the camera.
    func project(_ x: Double, _ y: Double, _ z: Double) -> CGPoint? {
        let c = toCamera(x, y, z)
        return c.z < Self.near ? nil : screen(c)
    }

    func depth(_ x: Double, _ y: Double, _ z: Double) -> Double { toCamera(x, y, z).z }

    /// Pixels per metre for something at this depth.
    func scaleAt(_ depth: Double) -> Double { focal / max(depth, Self.near) }

    /// Polygon given as x,y,z triples; clipped against the near plane. Nil when fully hidden.
    func polygon(_ xyz: [Double]) -> Path? {
        let n = xyz.count / 3
        guard n >= 3 else { return nil }
        let input = (0..<n).map { toCamera(xyz[$0 * 3], xyz[$0 * 3 + 1], xyz[$0 * 3 + 2]) }
        let clipped = clipNear(input)
        guard clipped.count >= 3 else { return nil }
        var path = Path()
        for (i, c) in clipped.enumerated() {
            let s = screen(c)
            guard s.x.isFinite, s.y.isFinite else { return nil }
            if i == 0 { path.move(to: s) } else { path.addLine(to: s) }
        }
        path.closeSubpath()
        return path
    }

    /// Floor rectangle (z = [z]).
    func floorRect(_ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double, z: Double = 0) -> Path? {
        polygon([x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z])
    }

    /// Line segment clipped against the near plane.
    func segment(_ x1: Double, _ y1: Double, _ z1: Double, _ x2: Double, _ y2: Double, _ z2: Double) -> (CGPoint, CGPoint)? {
        var a = toCamera(x1, y1, z1), b = toCamera(x2, y2, z2)
        if a.z < Self.near && b.z < Self.near { return nil }
        if a.z < Self.near { a = intersect(b, a) }
        if b.z < Self.near { b = intersect(a, b) }
        return (screen(a), screen(b))
    }

    private func clipNear(_ input: [CamPoint]) -> [CamPoint] {
        if input.allSatisfy({ $0.z >= Self.near }) { return input }
        var output: [CamPoint] = []
        for i in input.indices {
            let current = input[i], previous = input[(i + input.count - 1) % input.count]
            let currentIn = current.z >= Self.near, previousIn = previous.z >= Self.near
            if currentIn {
                if !previousIn { output.append(intersect(current, previous)) }
                output.append(current)
            } else if previousIn {
                output.append(intersect(previous, current))
            }
        }
        return output
    }

    /// Point on the segment inside → outside where it crosses the near plane.
    private func intersect(_ inside: CamPoint, _ outside: CamPoint) -> CamPoint {
        let t = (inside.z - Self.near) / (inside.z - outside.z)
        return CamPoint(x: inside.x + (outside.x - inside.x) * t, y: inside.y + (outside.y - inside.y) * t, z: Self.near)
    }
}

/// A shelf section extruded into a box. Display only, like the 2D map's shelf rectangles.
final class SceneShelf: Identifiable {
    let x0, y0, x1, y1, height: Double
    let color: Color
    let label: String
    /// Pickup point that belongs to this section, used for clicking a shelf to see its products.
    let point: MapPoint?
    let products: [Product]
    let front: Side?
    var centerX: Double { (x0 + x1) / 2 }
    var centerY: Double { (y0 + y1) / 2 }

    init(x0: Double, y0: Double, x1: Double, y1: Double, height: Double, color: Color, label: String,
         point: MapPoint?, products: [Product], front: Side?) {
        self.x0 = x0; self.y0 = y0; self.x1 = x1; self.y1 = y1; self.height = height
        self.color = color; self.label = label; self.point = point; self.products = products; self.front = front
    }
}

struct SceneWall { let x1, y1, x2, y2: Double }
struct SceneFloorPatch { let x0, y0, x1, y1: Double; let color: Color }
/// Hanging aisle sign above a zone, like the category signs in a real supermarket.
struct SceneSign { let x, y: Double; let text: String; let color: Color }

/// 3D-ready description of one store, built once from the same data as the 2D map.
final class StoreScene {
    static let shelfHeight = 1.35   // low classroom shelves keep the route visible
    static let wallHeight = 2.4
    static let eyeHeight = 1.6

    let store: Store
    let width: Double
    let depth: Double
    let floor: [SceneFloorPatch]
    let shelves: [SceneShelf]
    let walls: [SceneWall]
    let signs: [SceneSign]

    init(store: Store) {
        self.store = store
        width = store.width
        depth = store.height
        // Layout drawn from the server's points while the server sends no shapes of its own.
        let backdrop = demoBackdropFor(store)

        floor = (backdrop?.bands ?? store.zones.filter { $0.width > 0 && $0.height > 0 }).map {
            SceneFloorPatch(x0: $0.x, y0: $0.y, x1: $0.x + $0.width, y1: $0.y + $0.height, color: Color(argb: $0.color))
        }

        let shelfPoints = store.points.filter { $0.type == .shelf }
        shelves = (backdrop?.shelves ?? store.shelfUnits).map { r in
            let cx = r.x + r.width / 2, cy = r.y + r.height / 2
            var point = r.label.flatMap { Int($0) }.flatMap { store.pointsById[$0] }.flatMap { $0.type == .shelf ? $0 : nil }
            if point == nil, let label = r.label { point = store.points.first { $0.type == .shelf && $0.name.hasSuffix(" \(label)") } }
            if point == nil {
                point = shelfPoints.min { hypot2($0.x - cx, $0.y - cy) < hypot2($1.x - cx, $1.y - cy) }
                    .flatMap { hypot2($0.x - cx, $0.y - cy) < 1.6 ? $0 : nil }
            }
            let zone = backdrop?.bands.first { $0.contains(cx, cy) } ?? store.zoneAt(cx, cy)
            return SceneShelf(
                x0: r.x, y0: r.y, x1: r.x + r.width, y1: r.y + r.height, height: Self.shelfHeight,
                color: zone.map { Color(argb: $0.color) } ?? Color(hex: 0x90A4AE),
                label: point.map(Self.shortName) ?? r.label ?? "",
                point: point,
                products: point.map { p in store.products.filter { $0.shelfPointId == p.id } } ?? [],
                front: r.front)
        }

        let w = (backdrop?.walls ?? store.walls).map { SceneWall(x1: $0.x1, y1: $0.y1, x2: $0.x2, y2: $0.y2) }
        walls = !w.isEmpty ? w : [
            SceneWall(x1: 0, y1: 0, x2: store.width, y2: 0), SceneWall(x1: store.width, y1: 0, x2: store.width, y2: store.height),
            SceneWall(x1: store.width, y1: store.height, x2: 0, y2: store.height), SceneWall(x1: 0, y1: store.height, x2: 0, y2: 0),
        ]

        signs = (backdrop?.bands ?? store.zones).map { z in
            let x = backdrop != nil ? store.width / 2 : (z.labelX ?? (z.x + z.width / 2)).clamped(1, store.width - 1)
            let y = backdrop != nil ? (store.zones.first { $0.id == z.id }?.y ?? (z.y + z.height / 2)) : (z.labelY ?? (z.y + z.height / 2))
            let name = z.name.components(separatedBy: " &").first!.components(separatedBy: ",").first!
            return SceneSign(x: x, y: y, text: name, color: Color(argb: z.color))
        }
    }

    /// Nearest shelf box to a pickup point, to tell the customer on which side it is.
    func shelfFor(_ point: MapPoint) -> SceneShelf? {
        if let exact = shelves.first(where: { $0.point?.id == point.id }) { return exact }
        return shelves.min { hypot2($0.centerX - point.x, $0.centerY - point.y) < hypot2($1.centerX - point.x, $1.centerY - point.y) }
            .flatMap { hypot2($0.centerX - point.x, $0.centerY - point.y) < 1.6 ? $0 : nil }
    }

    /// "Shelf S12" → "S12", "Pickup point 10" → "10": short enough for a label in 3D.
    static func shortName(_ point: MapPoint) -> String {
        let name = point.name.replacingOccurrences(of: "Shelf ", with: "").trimmingCharacters(in: .whitespaces)
        if (1...4).contains(name.count) { return name }
        if let last = name.split(separator: " ").last, (1...4).contains(last.count) { return String(last) }
        return String(point.id)
    }
}

enum ViewMode: CaseIterable {
    /// Tilted camera behind the customer, heading-up (car navigation style).
    case follow
    /// Eye-level, first-person view along the walking direction.
    case pov
    /// Aerial view of the whole store with the full route.
    case overview

    var label: String {
        switch self { case .follow: return "3D"; case .pov: return "POV"; case .overview: return "Map" }
    }

    func next() -> ViewMode {
        let all = Self.allCases
        return all[(all.firstIndex(of: self)! + 1) % all.count]
    }
}

/**
 * State of the live navigation camera: where the customer is along the current leg, the smoothed
 * position/heading, view mode, free-look offsets from the mouse / trackpad and the route preview.
 *
 * The dot follows the customer's real movement (steps, beacon passes, zone changes). "Preview"
 * flies the dot along the route to the next stop and then back to where the customer really is;
 * the real movement keeps being tracked meanwhile.
 */
@MainActor
@Observable
final class LiveNavController {
    static let previewSpeed = 1.8    // route preview in m/s
    static let previewHoldSeconds = 1.2
    static let arriveMetres = 0.35
    /// Spacing of the leg samples when looking for the nearest spot inside a zone.
    static let areaSampleMetres = 0.2
    static let stepHistoryMillis: Int64 = 10_000
    static let blendSeconds = 0.9

    @ObservationIgnored private let scene: StoreScene
    private(set) var mode: ViewMode = .follow
    /// Where the dot is drawn along the leg: the customer's own position, or the preview.
    private(set) var progress = 0.0
    /// Where the customer really is along the leg (steps, beacons), also during a preview.
    private(set) var customerProgress = 0.0
    /// The route preview is running: the dot shows the way ahead, not the customer.
    private(set) var previewing = false
    private(set) var seconds = 0.0
    private(set) var userX = 0.0
    private(set) var userY = 0.0
    private(set) var heading = -Double.pi / 2
    private(set) var pose: CameraPose?
    private(set) var leg: RoutePolyline?
    /// Direction of the route just ahead of the customer (map radians).
    private(set) var routeHeading = -Double.pi / 2
    /// Where the phone points on the map (calibrated compass), or nil when the compass is off.
    /// While set, the 3D view and the arrow follow the phone instead of the route.
    var compassHeading: Double?

    /// Steps counted by the phone in this navigation (real movement, not the preview).
    private(set) var steps = 0
    /// [seconds] at the last step or beacon pass; the dot counts as "live" for a while after it.
    private(set) var lastMovementAt = -100.0
    private(set) var beaconFixes = 0
    @ObservationIgnored private var stepProgress = StepProgress()
    /// Recent steps on this leg: (wall-clock ms, metres the dot moved), to place late beacon passes.
    @ObservationIgnored private var recentSteps: [(Int64, Double)] = []

    /// The dot was moved by real steps or a beacon pass recently.
    var tracking: Bool { seconds - lastMovementAt < 4 }

    /// How far the customer must turn to face the route: negative = left, positive = right.
    var turnToRoute: Double? { compassHeading.map { _ in angleDelta(heading, routeHeading) } }

    private var yawOffset = 0.0
    private var pitchOffset = 0.0
    private var zoom = 1.0
    @ObservationIgnored private var recentering = false
    @ObservationIgnored private var previewHold = 0.0
    @ObservationIgnored private var legKey: String?
    @ObservationIgnored private var blendFrom: CameraPose?
    @ObservationIgnored private var blendT = 0.0

    init(scene: StoreScene) { self.scene = scene }

    var freeLook: Bool { abs(yawOffset) > 0.03 || abs(pitchOffset) > 0.03 || abs(zoom - 1) > 0.03 }
    var arrived: Bool { leg.map { customerProgress >= $0.length - Self.arriveMetres } ?? false }

    /// Moves the customer's own position; the drawn dot follows unless a preview is running.
    private func setCustomer(_ value: Double) {
        customerProgress = value
        if !previewing { progress = value }
    }

    /// New leg from the planner (after Picked/Skip or a beacon update). The customer is at its start.
    func setLeg(_ key: String, _ polyline: RoutePolyline) {
        guard key != legKey else { return }
        let first = legKey == nil
        legKey = key
        leg = polyline
        progress = 0
        customerProgress = 0
        previewing = false
        stepProgress.onNewLeg()
        recentSteps.removeAll()
        if first {
            (userX, userY) = polyline.pointAt(0)
            if let h = polyline.headingAt(0) { heading = h; routeHeading = h }
        }
    }

    func clearLeg() { leg = nil; legKey = nil }

    /// The phone detected a real step: the dot moves along the leg (forward, back or not at all,
    /// depending on where the phone points). Also counted during a preview.
    func onStep(now: Int64 = nowMillis()) {
        guard let current = leg else { return }
        let before = customerProgress
        setCustomer(stepProgress.onStep(progress: customerProgress, leg: current, heading: compassHeading))
        recentSteps.append((now, customerProgress - before))
        recentSteps.removeAll { now - $0.0 > Self.stepHistoryMillis }
        steps += 1
        lastMovementAt = seconds
    }

    /// The customer walked right past a beacon at (x, y) at [at]: put the dot there (removes drift),
    /// plus the steps taken since that moment – the pass is detected a little late.
    func onBeaconPass(_ x: Double, _ y: Double, at: Int64 = nowMillis()) {
        guard let current = leg else { return }
        let later = recentSteps.filter { $0.0 > at }
        guard let fixed = stepProgress.onFix(leg: current, x: x, y: y, stepsAfter: later.count,
                                             advanceAfter: later.reduce(0) { $0 + $1.1 }) else { return }
        setCustomer(fixed)
        beaconFixes += 1
        lastMovementAt = seconds
    }

    /// The beacons place the customer in an area (e.g. "fits zone B2" or "between B1 and B2") while
    /// the dot is outside it: move the dot to the nearest spot of this leg inside the area – its near
    /// edge, not the beacon itself, because the zone is confirmed a little late and the customer is
    /// usually just across the border. Coarser than a beacon pass, so no step learning.
    @discardableResult
    func onAreaConfirmed(_ inArea: (Double, Double) -> Bool) -> Bool {
        guard let current = leg else { return false }
        let here = current.pointAt(customerProgress)
        if inArea(here.0, here.1) { return false }
        var best: Double?
        var d = 0.0
        while true {
            let p = current.pointAt(d)
            if inArea(p.0, p.1), best.map({ abs(d - customerProgress) < abs($0 - customerProgress) }) ?? true { best = d }
            if d >= current.length { break }
            d = min(d + Self.areaSampleMetres, current.length)
        }
        guard let target = best else { return false }
        setCustomer(target)
        stepProgress.onNewLeg() // the step count since the last beacon pass no longer matches
        recentSteps.removeAll()
        lastMovementAt = seconds
        return true
    }

    /// Starts the route preview (from where the customer is to the next stop), or stops it.
    func togglePreview() {
        if previewing { endPreview(); return }
        guard let current = leg, customerProgress < current.length - Self.arriveMetres else { return }
        progress = customerProgress
        previewHold = 0
        previewing = true
    }

    private func endPreview() {
        previewing = false
        progress = customerProgress // the dot glides back to the customer
    }

    func changeMode(_ to: ViewMode? = nil) {
        let target = to ?? mode.next()
        guard target != mode else { return }
        blendFrom = pose; blendT = 0
        mode = target
        yawOffset = 0; pitchOffset = 0; zoom = 1
    }

    func recenter() { recentering = true }

    /// Drag = look around / orbit, scroll / pinch = zoom, rotate gesture = turn.
    func onDrag(dx: Double, dy: Double, width: Double) {
        recentering = false
        let k = 2.6 / max(width, 1)
        yawOffset -= dx * k
        pitchOffset = (pitchOffset - dy * k * 0.7).clamped(-0.9, 0.9)
    }

    func onRotate(radians: Double) { recentering = false; yawOffset -= radians }

    func onZoom(_ factor: Double) {
        recentering = false
        if mode != .pov && factor > 0 { zoom = (zoom / factor).clamped(0.35, 2.6) }
    }

    func zoomIn() { onZoom(1 / 0.7) }

    /// One animation frame.
    func step(_ dt: Double) {
        seconds += dt
        if let current = leg {
            if previewing {
                if progress < current.length - 0.01 {
                    progress = min(progress + dt * Self.previewSpeed, current.length)
                } else {
                    previewHold += dt // stay at the stop for a moment, then back to the customer
                    if previewHold >= Self.previewHoldSeconds { endPreview() }
                }
            }
            let (tx, ty) = current.pointAt(progress)
            let follow = 1 - exp(-dt * 8)
            userX += (tx - userX) * follow
            userY += (ty - userY) * follow
            if let look = current.headingAt(min(progress + 0.45, current.length)) { routeHeading = look }
        }
        // Heading-up: follow the phone when the compass is on, otherwise the route direction.
        if let compass = compassHeading {
            heading += angleDelta(heading, compass) * (1 - exp(-dt * 7))
        } else if leg != nil {
            heading += angleDelta(heading, routeHeading) * (1 - exp(-dt * 4.5))
        }
        if recentering {
            let decay = exp(-dt * 6)
            yawOffset *= decay; pitchOffset *= decay; zoom = 1 + (zoom - 1) * decay
            if !freeLook { yawOffset = 0; pitchOffset = 0; zoom = 1; recentering = false }
        }
        let target = targetPose()
        if let from = blendFrom {
            blendT = min(blendT + dt / Self.blendSeconds, 1)
            if blendT >= 1 { blendFrom = nil }
            let t = blendT
            pose = from.lerp(target, t * t * (3 - 2 * t))
        } else {
            pose = target
        }
    }

    private func targetPose() -> CameraPose {
        switch mode {
        case .follow:
            let yaw = heading + yawOffset
            let pitch = (0.68 + pitchOffset).clamped(0.22, 1.5)
            let dist = 4.6 * zoom
            let tx = userX + cos(yaw) * 1.2, ty = userY + sin(yaw) * 1.2
            return CameraPose(x: tx - dist * cos(pitch) * cos(yaw), y: ty - dist * cos(pitch) * sin(yaw), z: dist * sin(pitch),
                              yaw: yaw, pitch: pitch, fovDegrees: 58)
        case .pov:
            let yaw = heading + yawOffset
            return CameraPose(x: userX - cos(yaw) * 0.45, y: userY - sin(yaw) * 0.45, z: StoreScene.eyeHeight,
                              yaw: yaw, pitch: (0.36 + pitchOffset).clamped(-0.4, 1.3), fovDegrees: 66)
        case .overview:
            let yaw = -Double.pi / 2 + yawOffset
            let pitch = (1.02 + pitchOffset).clamped(0.45, 1.56)
            let dist = max(scene.width, scene.depth) * 1.3 * zoom
            let tx = scene.width / 2, ty = scene.depth / 2 + 0.6
            return CameraPose(x: tx - dist * cos(pitch) * cos(yaw), y: ty - dist * cos(pitch) * sin(yaw), z: dist * sin(pitch),
                              yaw: yaw, pitch: pitch, fovDegrees: 50)
        }
    }
}
