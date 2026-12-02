import SwiftUI

private let skyTop = Color(hex: 0xD5DEE8)
private let skyBottom = Color(hex: 0xF1F3F5)
private let ground = Color(hex: 0xE2E6DE)
private let storeFloor = Color(hex: 0xF8F8F4)
private let wallColor = Color(hex: 0xCAD2DA)
private let productColors: [Color] = [0xE53935, 0xFFB300, 0x43A047, 0x1E88E5, 0x8E24AA, 0xF4511E, 0x00897B, 0xFDD835].map { Color(hex: $0) }

/// What the scene needs for one frame.
struct SceneFrame {
    let pose: CameraPose
    let leg: RoutePolyline?
    let progress: Double
    let laterLegs: [RoutePolyline]
    let nextManeuver: Maneuver?
    let destination: MapPoint?
    let destinationLabel: String?
    let destinationIsCheckout: Bool
    let laterStops: [(MapPoint, String)]
    let targetShelf: SceneShelf?
    let selectedShelf: SceneShelf?
    let userX, userY, userHeading: Double
    let showPuck: Bool
    let puckConfident: Bool
    let seconds: Double
}

/// Screen area of a drawn shelf, for clicking it.
struct ShelfHit { let bounds: CGRect; let depth: Double; let shelf: SceneShelf }

private func rgba(_ color: Color) -> (Double, Double, Double, Double) { color.rgba }

private func shade(_ color: Color, _ factor: Double) -> Color {
    let (r, g, b, a) = rgba(color)
    return Color(.sRGB, red: (r * factor).clamped(0, 1), green: (g * factor).clamped(0, 1), blue: (b * factor).clamped(0, 1), opacity: a)
}

private func mix(_ a: Color, _ b: Color, _ t: Double) -> Color {
    let (r1, g1, b1, a1) = rgba(a), (r2, g2, b2, a2) = rgba(b)
    return Color(.sRGB, red: r1 + (r2 - r1) * t, green: g1 + (g2 - g1) * t, blue: b1 + (b2 - b1) * t, opacity: a1 + (a2 - a1) * t)
}

/**
 * Draws the store in perspective (painter's algorithm): sky and floor, the route as a ribbon on
 * the floor with moving chevrons, the next turn arrow, extruded shelves, hanging zone signs,
 * the destination pin and the customer's arrow.
 */
struct SceneRenderer {
    let scene: StoreScene
    let frame: SceneFrame
    let size: CGSize
    var hits: [ShelfHit] = []

    mutating func draw(_ ctx: inout GraphicsContext) {
        let pr = Projector(frame.pose, width: size.width, height: size.height)
        hits.removeAll()

        // Background
        ctx.fill(Path(CGRect(origin: .zero, size: size)),
                 with: .linearGradient(Gradient(colors: [skyTop, skyBottom]), startPoint: .zero, endPoint: CGPoint(x: 0, y: size.height)))
        if let p = pr.floorRect(-40, -40, scene.width + 40, scene.depth + 40) { ctx.fill(p, with: .color(ground)) }
        if let p = pr.floorRect(0, 0, scene.width, scene.depth) { ctx.fill(p, with: .color(storeFloor)) }
        for patch in scene.floor {
            if let p = pr.floorRect(patch.x0, patch.y0, patch.x1, patch.y1) { ctx.fill(p, with: .color(patch.color.opacity(0.16))) }
        }
        // Floor tiles: 1 m grid gives depth when walking
        let gridWidth = max(1, size.width / 900)
        var gx = 1.0
        while gx < scene.width {
            if let (a, b) = pr.segment(gx, 0, 0, gx, scene.depth, 0) { line(&ctx, a, b, .black.opacity(0.05), gridWidth) }
            gx += 1
        }
        var gy = 1.0
        while gy < scene.depth {
            if let (a, b) = pr.segment(0, gy, 0, scene.width, gy, 0) { line(&ctx, a, b, .black.opacity(0.05), gridWidth) }
            gy += 1
        }

        // Route
        for later in frame.laterLegs { ribbon(&ctx, pr, later.remainingPoints(0), 0.15, Color.routeBlue.opacity(0.35), z: 0.004) }
        if let leg = frame.leg, leg.length > 0.05 {
            let ahead = leg.remainingPoints(frame.progress)
            ribbon(&ctx, pr, ahead, 0.25, .routeBlueDark, z: 0.008)
            ribbon(&ctx, pr, ahead, 0.19, .routeBlue, z: 0.010)
            chevrons(&ctx, pr, leg)
            if let m = frame.nextManeuver, m.type != .arrive, m.type != .depart { turnArrow(&ctx, pr, leg, m) }
        }

        // Destination ring on the floor (pulsing)
        if let d = frame.destination {
            let pulse = (sin(frame.seconds * 3) + 1) / 2
            floorDisc(&ctx, pr, d.x, d.y, 0.32 + 0.22 * pulse, Color.destinationRed.opacity(0.18 + 0.12 * (1 - pulse)), 0.012)
            floorDisc(&ctx, pr, d.x, d.y, 0.16, Color.destinationRed.opacity(0.85), 0.014)
        }

        // Customer halo (before shelves so a shelf can cover it)
        let puckCam = pr.toCamera(frame.userX, frame.userY, 0.3)
        let puckScreen = frame.showPuck && puckCam.z > Projector.near ? pr.screen(puckCam) : nil
        if frame.showPuck {
            floorDisc(&ctx, pr, frame.userX, frame.userY, frame.puckConfident ? 0.75 : 1.4,
                      Color.routeBlue.opacity(frame.puckConfident ? 0.16 : 0.10), 0.016)
        }

        // Walls and shelves (far to near)
        let camX = frame.pose.x, camY = frame.pose.y
        let camInside = (0...scene.width).contains(camX) && (0...scene.depth).contains(camY)
        let frontWalls = scene.walls.filter { !camInside && separates($0, camX, camY) }
        let backWalls = scene.walls.filter { camInside || !separates($0, camX, camY) }
        for wall in backWalls { drawWall(&ctx, pr, wall, wallColor.opacity(0.92), alpha: 0.92) }

        let sorted = scene.shelves.sorted { hypot2($0.centerX - camX, $0.centerY - camY) > hypot2($1.centerX - camX, $1.centerY - camY) }
        let focusScreen = puckScreen ?? frame.destination.flatMap { pr.project($0.x, $0.y, 0.2) }
        let focusDepth = puckScreen != nil ? puckCam.z : (frame.destination.map { pr.depth($0.x, $0.y, 0.2) } ?? .greatestFiniteMagnitude)
        for (index, shelf) in sorted.enumerated() { drawShelf(&ctx, pr, shelf, index, focusScreen, focusDepth) }
        for wall in frontWalls { drawWall(&ctx, pr, wall, wallColor.opacity(0.14), alpha: 0.14) }

        // Hanging zone signs
        let signs = scene.signs.map { ($0, pr.depth($0.x, $0.y, 2.2)) }.filter { $0.1 > 0.9 }.sorted { $0.1 > $1.1 }
        for (sign, depth) in signs { drawSign(&ctx, pr, sign, depth) }

        // Pins
        for (point, label) in frame.laterStops { pin(&ctx, pr, point, label, small: true, checkout: false) }
        if let d = frame.destination {
            pin(&ctx, pr, d, frame.destinationLabel ?? "", small: false, checkout: frame.destinationIsCheckout, bob: sin(frame.seconds * 2.2) * 0.05)
        }

        // Customer arrow
        if frame.showPuck { puck(&ctx, pr) }
    }

    // MARK: Primitives

    private func line(_ ctx: inout GraphicsContext, _ a: CGPoint, _ b: CGPoint, _ color: Color, _ width: Double, cap: CGLineCap = .butt) {
        var p = Path(); p.move(to: a); p.addLine(to: b)
        ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: width, lineCap: cap))
    }

    private func circle(_ c: CGPoint, _ r: Double) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)) }

    /// Whether a store wall lies between the camera (outside the store) and the store itself.
    private func separates(_ wall: SceneWall, _ camX: Double, _ camY: Double) -> Bool {
        let horizontal = abs(wall.y1 - wall.y2) < 0.01, vertical = abs(wall.x1 - wall.x2) < 0.01
        if horizontal && wall.y1 <= 0.01 { return camY < 0 }
        if horizontal && wall.y1 >= scene.depth - 0.01 { return camY > scene.depth }
        if vertical && wall.x1 <= 0.01 { return camX < 0 }
        if vertical && wall.x1 >= scene.width - 0.01 { return camX > scene.width }
        return false
    }

    private func drawWall(_ ctx: inout GraphicsContext, _ pr: Projector, _ wall: SceneWall, _ color: Color, alpha: Double) {
        let h = StoreScene.wallHeight
        if let p = pr.polygon([wall.x1, wall.y1, 0, wall.x2, wall.y2, 0, wall.x2, wall.y2, h, wall.x1, wall.y1, h]) {
            ctx.fill(p, with: .color(color))
        }
        if let (a, b) = pr.segment(wall.x1, wall.y1, h, wall.x2, wall.y2, h) {
            line(&ctx, a, b, Color(hex: 0x9AA5B1).opacity(alpha), max(1.5, size.width / 500))
        }
    }

    /// Polyline drawn as a flat ribbon on the floor with round joins.
    private func ribbon(_ ctx: inout GraphicsContext, _ pr: Projector, _ pts: [(Double, Double)], _ halfWidth: Double, _ color: Color, z: Double) {
        guard pts.count >= 2 else { return }
        for (a, b) in pts.zipWithNext() {
            let dx = b.0 - a.0, dy = b.1 - a.1
            let len = hypot2(dx, dy)
            if len < 0.001 { continue }
            let nx = -dy / len * halfWidth, ny = dx / len * halfWidth
            if let p = pr.polygon([a.0 + nx, a.1 + ny, z, b.0 + nx, b.1 + ny, z, b.0 - nx, b.1 - ny, z, a.0 - nx, a.1 - ny, z]) {
                ctx.fill(p, with: .color(color))
            }
        }
        for (x, y) in pts.dropFirst() { floorDisc(&ctx, pr, x, y, halfWidth, color, z) }
    }

    private func floorDisc(_ ctx: inout GraphicsContext, _ pr: Projector, _ x: Double, _ y: Double, _ r: Double, _ color: Color, _ z: Double, sides: Int = 18) {
        var xyz: [Double] = []
        xyz.reserveCapacity(sides * 3)
        for i in 0..<sides {
            let a = 2 * Double.pi * Double(i) / Double(sides)
            xyz += [x + cos(a) * r, y + sin(a) * r, z]
        }
        if let p = pr.polygon(xyz) { ctx.fill(p, with: .color(color)) }
    }

    /// Floor polygon in local coordinates (forward, left) around (x, y) facing [heading].
    private func localPolygon(_ x: Double, _ y: Double, _ heading: Double, _ z: Double, _ local: [Double]) -> [Double] {
        let fx = cos(heading), fy = sin(heading)
        let lx = fy, ly = -fx // y grows to the front, so left = (fy, -fx)
        var out: [Double] = []
        for i in 0..<(local.count / 2) {
            let f = local[i * 2], l = local[i * 2 + 1]
            out += [x + fx * f + lx * l, y + fy * f + ly * l, z]
        }
        return out
    }

    private static let chevron: [Double] = [0.11, 0, -0.04, 0.13, -0.09, 0.13, 0.03, 0, -0.09, -0.13, -0.04, -0.13]

    /// White chevrons that move along the route, like the animated arrows of a live navigation.
    private func chevrons(_ ctx: inout GraphicsContext, _ pr: Projector, _ leg: RoutePolyline) {
        let spacing = 0.8
        var s = frame.progress + 0.35 + (frame.seconds * 0.9).truncatingRemainder(dividingBy: spacing)
        while s < leg.length - 0.25 {
            let (x, y) = leg.pointAt(s)
            guard let heading = leg.headingAt(s) else { break }
            if let p = pr.polygon(localPolygon(x, y, heading, 0.012, Self.chevron)) { ctx.fill(p, with: .color(.white.opacity(0.85))) }
            s += spacing
        }
    }

    /// Large white arrow on the floor at the next corner, showing which way to turn.
    private func turnArrow(_ ctx: inout GraphicsContext, _ pr: Projector, _ leg: RoutePolyline, _ m: Maneuver) {
        guard let inHeading = leg.headingAt(m.atMetres - 0.05), let outHeading = leg.headingAt(m.atMetres + 0.05) else { return }
        let before = 0.75, after = min(0.6, max(m.metresAfter, 0.3))
        let sx = m.x - cos(inHeading) * before, sy = m.y - sin(inHeading) * before
        let ex = m.x + cos(outHeading) * (after - 0.18), ey = m.y + sin(outHeading) * (after - 0.18)
        ribbon(&ctx, pr, [(sx, sy), (m.x, m.y), (ex, ey)], 0.075, .white, z: 0.014)
        if let p = pr.polygon(localPolygon(ex, ey, outHeading, 0.015, [0.26, 0, 0, 0.17, 0, -0.17])) { ctx.fill(p, with: .color(.white)) }
    }

    private mutating func drawShelf(_ ctx: inout GraphicsContext, _ pr: Projector, _ shelf: SceneShelf, _ seed: Int,
                                    _ focusScreen: CGPoint?, _ focusDepth: Double) {
        let h = shelf.height
        let camX = frame.pose.x, camY = frame.pose.y, camZ = frame.pose.z

        // Screen bounds from the 8 corners
        var left = Double.greatestFiniteMagnitude, top = Double.greatestFiniteMagnitude
        var right = -Double.greatestFiniteMagnitude, bottom = -Double.greatestFiniteMagnitude
        var visibleCorners = 0
        for x in [shelf.x0, shelf.x1] { for y in [shelf.y0, shelf.y1] { for z in [0, h] {
            if let s = pr.project(x, y, z) {
                visibleCorners += 1
                left = min(left, s.x); right = max(right, s.x); top = min(top, s.y); bottom = max(bottom, s.y)
            }
        } } }
        guard visibleCorners > 0 else { return }
        let depth = pr.depth(shelf.centerX, shelf.centerY, h / 2)
        let bounds = CGRect(x: left, y: top, width: right - left, height: bottom - top)
        if right < 0 || left > size.width || bottom < 0 || top > size.height { return }

        // Fade a shelf that hides the customer or the destination.
        let hidesFocus = focusScreen.map { depth < focusDepth && visibleCorners == 8 && bounds.contains($0) } ?? false
        let alpha = hidesFocus ? 0.38 : 1.0
        let isTarget = shelf === frame.targetShelf, isSelected = shelf === frame.selectedShelf
        let base = mix(shelf.color, .white, 0.30)

        struct Face { let side: Side; let xyz: [Double]; let light, cx, cy, nx, ny: Double }
        let faces = [
            Face(side: .N, xyz: [shelf.x0, shelf.y0, 0, shelf.x1, shelf.y0, 0, shelf.x1, shelf.y0, h, shelf.x0, shelf.y0, h], light: 0.90, cx: shelf.centerX, cy: shelf.y0, nx: 0, ny: -1),
            Face(side: .E, xyz: [shelf.x1, shelf.y0, 0, shelf.x1, shelf.y1, 0, shelf.x1, shelf.y1, h, shelf.x1, shelf.y0, h], light: 0.76, cx: shelf.x1, cy: shelf.centerY, nx: 1, ny: 0),
            Face(side: .S, xyz: [shelf.x1, shelf.y1, 0, shelf.x0, shelf.y1, 0, shelf.x0, shelf.y1, h, shelf.x1, shelf.y1, h], light: 0.84, cx: shelf.centerX, cy: shelf.y1, nx: 0, ny: 1),
            Face(side: .W, xyz: [shelf.x0, shelf.y1, 0, shelf.x0, shelf.y0, 0, shelf.x0, shelf.y0, h, shelf.x0, shelf.y1, h], light: 0.70, cx: shelf.x0, cy: shelf.centerY, nx: -1, ny: 0),
        ]
        let outline = shade(shelf.color, 0.55).opacity(0.55 * alpha)
        let lineWidth = max(1, size.width / 700)
        for face in faces {
            let facing = (camX - face.cx) * face.nx + (camY - face.cy) * face.ny
            guard facing > 0, let path = pr.polygon(face.xyz) else { continue }
            ctx.fill(path, with: .color(shade(base, face.light).opacity(alpha)))
            if let front = shelf.front, face.side == front {
                drawProducts(&ctx, pr, shelf, front, seed, alpha)
            } else {
                for level in [0.35, 0.7, 1.05] {
                    let p = face.xyz
                    if let (a, b) = pr.segment(p[0], p[1], level, p[3], p[4], level) { line(&ctx, a, b, outline, lineWidth) }
                }
            }
            ctx.stroke(path, with: .color(outline), lineWidth: lineWidth)
        }
        if camZ > h, let topPath = pr.polygon([shelf.x0, shelf.y0, h, shelf.x1, shelf.y0, h, shelf.x1, shelf.y1, h, shelf.x0, shelf.y1, h]) {
            ctx.fill(topPath, with: .color(mix(base, .white, 0.25).opacity(alpha)))
            if isTarget || isSelected {
                let pulse = (sin(frame.seconds * 4) + 1) / 2
                let c = isTarget ? Color.fcAmber : Color.routeBlue
                ctx.fill(topPath, with: .color(c.opacity(0.35 + 0.35 * pulse)))
                ctx.stroke(topPath, with: .color(c), style: StrokeStyle(lineWidth: lineWidth * 3, lineJoin: .round))
            } else {
                ctx.stroke(topPath, with: .color(outline), lineWidth: lineWidth)
            }
        }
        hits.append(ShelfHit(bounds: bounds, depth: depth, shelf: shelf))

        // Section code on top of the shelf
        if !shelf.label.isEmpty && depth > 0.4 && (depth < 8 || isTarget || isSelected),
           let anchor = pr.project(shelf.centerX, shelf.centerY, h + 0.12) {
            let px = (pr.scaleAt(depth) * 0.20).clamped(9, 22)
            chipLabel(&ctx, shelf.label, anchor, fontPx: px,
                      background: isTarget ? .fcAmber : Color.white.opacity(0.9 * alpha),
                      foreground: isTarget ? .black : shade(shelf.color, 0.5).opacity(alpha))
        }
    }

    /// Rows of coloured "products" on the pickup side of a shelf.
    private func drawProducts(_ ctx: inout GraphicsContext, _ pr: Projector, _ shelf: SceneShelf, _ side: Side, _ seed: Int, _ alpha: Double) {
        let alongX = side == .N || side == .S
        let start = alongX ? shelf.x0 : shelf.y0, end = alongX ? shelf.x1 : shelf.y1
        let fixed: Double = switch side {
        case .N: shelf.y0 - 0.005
        case .S: shelf.y1 + 0.005
        case .W: shelf.x0 - 0.005
        case .E: shelf.x1 + 0.005
        }
        let count = 5
        let step = (end - start) / Double(count)
        for (row, z0) in [0.08, 0.43, 0.78].enumerated() {
            for i in 0..<count {
                let a = start + step * Double(i) + step * 0.1, b = start + step * Double(i + 1) - step * 0.1
                let topZ = z0 + 0.24
                let xyz = alongX ? [a, fixed, z0, b, fixed, z0, b, fixed, topZ, a, fixed, topZ]
                    : [fixed, a, z0, fixed, b, z0, fixed, b, topZ, fixed, a, topZ]
                let color = productColors[(seed * 7 + row * 3 + i * 5) % productColors.count]
                if let p = pr.polygon(xyz) { ctx.fill(p, with: .color(mix(color, .white, 0.15).opacity(alpha))) }
            }
            let boardZ = z0 - 0.02
            let board = alongX ? pr.segment(start, fixed, boardZ, end, fixed, boardZ) : pr.segment(fixed, start, boardZ, fixed, end, boardZ)
            if let (p, q) = board { line(&ctx, p, q, Color(hex: 0x5F6B73).opacity(alpha), max(1.5, size.width / 500)) }
        }
    }

    private func drawSign(_ ctx: inout GraphicsContext, _ pr: Projector, _ sign: SceneSign, _ depth: Double) {
        guard let anchor = pr.project(sign.x, sign.y, 2.25) else { return }
        let px = (pr.scaleAt(depth) * 0.17).clamped(8, 20)
        if let topPoint = pr.project(sign.x, sign.y, StoreScene.wallHeight) {
            line(&ctx, topPoint, anchor, Color(hex: 0x78909C), max(1, size.width / 900))
        }
        chipLabel(&ctx, sign.text, anchor, fontPx: px, background: sign.color, foreground: .white)
    }

    private func chipLabel(_ ctx: inout GraphicsContext, _ label: String, _ center: CGPoint, fontPx: Double,
                           background: Color, foreground: Color, bold: Bool = true) {
        let text = ctx.resolve(Text(label).font(.system(size: max(7, fontPx), weight: bold ? .bold : .semibold)).foregroundStyle(foreground))
        let measured = text.measure(in: CGSize(width: 2000, height: 200))
        let padH = fontPx * 0.45, padV = fontPx * 0.18
        let w = measured.width + padH * 2, h = measured.height + padV * 2
        let rect = CGRect(x: center.x - w / 2, y: center.y - h / 2, width: w, height: h)
        ctx.fill(Path(roundedRect: rect.offsetBy(dx: 0, dy: h * 0.08), cornerRadius: h / 2), with: .color(.black.opacity(0.12)))
        ctx.fill(Path(roundedRect: rect, cornerRadius: h / 2), with: .color(background))
        ctx.draw(text, at: center, anchor: .center)
    }

    /// Map pin standing on the floor: pole + round head with the stop label.
    private func pin(_ ctx: inout GraphicsContext, _ pr: Projector, _ point: MapPoint, _ label: String,
                     small: Bool, checkout: Bool, bob: Double = 0) {
        let headZ = (small ? 1.75 : 2.0) + bob
        guard let base = pr.project(point.x, point.y, 0), let head = pr.project(point.x, point.y, headZ) else { return }
        let depth = pr.depth(point.x, point.y, headZ)
        guard depth >= 0.5 else { return }
        let color: Color = small ? Color(hex: 0x5E7C99) : (checkout ? Color(hex: 0x5D4037) : .destinationRed)
        let radius = (pr.scaleAt(depth) * (small ? 0.13 : 0.2)).clamped(7, 26)
        line(&ctx, base, head, color.opacity(0.8), max(2, radius * 0.18), cap: .round)
        ctx.fill(circle(CGPoint(x: head.x, y: head.y + radius * 0.12), radius * 1.08), with: .color(.black.opacity(0.15)))
        ctx.fill(circle(head, radius * 1.12), with: .color(.white))
        ctx.fill(circle(head, radius), with: .color(color))
        let short = small || label.count <= 3 ? label : ""
        if !short.isEmpty {
            let text = ctx.resolve(Text(short).font(.system(size: max(7, radius * 0.9), weight: .bold)).foregroundStyle(.white))
            ctx.draw(text, at: head, anchor: .center)
        } else {
            ctx.fill(circle(head, radius * 0.38), with: .color(.white))
        }
        if !small && label.count > 3 {
            chipLabel(&ctx, label, CGPoint(x: head.x, y: head.y - radius * 2.1), fontPx: radius * 0.75, background: .white, foreground: color)
        }
    }

    private static let puckShape: [Double] = [0.42, 0, -0.28, 0.3, -0.12, 0, -0.28, -0.3]
    private static let puckBorder: [Double] = [0.54, 0, -0.36, 0.39, -0.15, 0, -0.36, -0.39]

    /// Navigation arrow on the floor, pointing in the walking direction.
    private func puck(_ ctx: inout GraphicsContext, _ pr: Projector) {
        let x = frame.userX, y = frame.userY, heading = frame.userHeading
        if let p = pr.polygon(localPolygon(x, y + 0.04, heading, 0.02, Self.puckBorder)) { ctx.fill(p, with: .color(.black.opacity(0.18))) }
        if let p = pr.polygon(localPolygon(x, y, heading, 0.03, Self.puckBorder)) { ctx.fill(p, with: .color(.white)) }
        if let p = pr.polygon(localPolygon(x, y, heading, 0.035, Self.puckShape)) {
            ctx.fill(p, with: .color(frame.puckConfident ? Color.routeBlue : Color(hex: 0x8A9199)))
        }
    }
}

/// Turn arrow as drawn in a navigation banner.
struct ManeuverGlyph: View {
    let type: ManeuverType
    let side: TargetSide?
    var size: CGFloat = 40
    var color: Color = .white

    var body: some View {
        Canvas { ctx, canvasSize in draw(&ctx, canvasSize.width) }
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }

    private func draw(_ ctx: inout GraphicsContext, _ w: Double) {
        func p(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: x * w, y: y * w) }
        let points: [CGPoint]
        switch type {
        case .depart, .straight: points = [p(0.5, 0.92), p(0.5, 0.2)]
        case .left: points = [p(0.66, 0.92), p(0.66, 0.45), p(0.2, 0.45)]
        case .right: points = [p(0.34, 0.92), p(0.34, 0.45), p(0.8, 0.45)]
        case .slightLeft: points = [p(0.62, 0.92), p(0.62, 0.6), p(0.3, 0.24)]
        case .slightRight: points = [p(0.38, 0.92), p(0.38, 0.6), p(0.7, 0.24)]
        case .sharpLeft: points = [p(0.68, 0.92), p(0.68, 0.3), p(0.28, 0.68)]
        case .sharpRight: points = [p(0.32, 0.92), p(0.32, 0.3), p(0.72, 0.68)]
        case .uTurn:
            var pts = [p(0.66, 0.92), p(0.66, 0.42)]
            for i in 1...8 {
                let a = Double.pi * Double(i) / 8
                pts.append(p(0.5 + 0.16 * cos(a), 0.42 - 0.16 * sin(a)))
            }
            pts.append(p(0.34, 0.7))
            points = pts
        case .arrive: points = []
        }
        let stroke = w * 0.13
        if type == .arrive {
            // Destination pin, shifted to the side the shelf is on
            let dx: Double = side == .left ? -0.16 : (side == .right ? 0.16 : 0)
            let c = p(0.5 + dx, 0.36)
            var pin = Path()
            pin.move(to: CGPoint(x: c.x, y: c.y + w * 0.5))
            pin.addLine(to: CGPoint(x: c.x - w * 0.2, y: c.y + w * 0.1))
            pin.addLine(to: CGPoint(x: c.x + w * 0.2, y: c.y + w * 0.1))
            pin.closeSubpath()
            ctx.fill(pin, with: .color(color))
            ctx.fill(Path(ellipseIn: CGRect(x: c.x - w * 0.24, y: c.y - w * 0.24, width: w * 0.48, height: w * 0.48)), with: .color(color))
            ctx.fill(Path(ellipseIn: CGRect(x: c.x - w * 0.09, y: c.y - w * 0.09, width: w * 0.18, height: w * 0.18)), with: .color(.black.opacity(0.25)))
            if side == .left || side == .right {
                let x = side == .left ? 0.86 : 0.14
                var l = Path(); l.move(to: p(x, 0.92)); l.addLine(to: p(x, 0.2))
                ctx.stroke(l, with: .color(color.opacity(0.6)), style: StrokeStyle(lineWidth: stroke * 0.6, lineCap: .round))
            }
            return
        }
        let tip = points.last!, prev = points[points.count - 2]
        let a = atan2(Double(tip.y - prev.y), Double(tip.x - prev.x))
        var stem = Array(points.dropLast())
        stem.append(CGPoint(x: tip.x - cos(a) * w * 0.16, y: tip.y - sin(a) * w * 0.16))
        var path = Path()
        path.move(to: stem[0])
        stem.dropFirst().forEach { path.addLine(to: $0) }
        ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: stroke, lineCap: .butt, lineJoin: .round))
        var head = Path()
        head.move(to: CGPoint(x: tip.x + cos(a) * w * 0.04, y: tip.y + sin(a) * w * 0.04))
        let back = w * 0.24, half = w * 0.2
        let bx = tip.x - cos(a) * back, by = tip.y - sin(a) * back
        head.addLine(to: CGPoint(x: bx + sin(a) * half, y: by - cos(a) * half))
        head.addLine(to: CGPoint(x: bx - sin(a) * half, y: by + cos(a) * half))
        head.closeSubpath()
        ctx.fill(head, with: .color(color))
    }
}
