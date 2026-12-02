import SwiftUI

/// Cosmetic backdrop only; never used by the route planner, positioning or product lookups.
struct DemoMapBackdrop {
    let bands: [Zone]
    let shelves: [MapRect]
    let walls: [Wall]
}

private func near(_ a: Double, _ b: Double) -> Bool { abs(a - b) < 0.01 }

func supportsDemoBackdrop(_ store: Store) -> Bool {
    guard store.id == 1, store.name == "Demo Store", store.width == 9, store.height == 12,
          store.shelfUnits.isEmpty, store.walls.isEmpty,
          let entrance = store.pointsById[store.entrancePointId], let exit = store.pointsById[store.checkoutPointId],
          near(entrance.x, 4.5), near(entrance.y, 11.7), near(exit.x, 4.5), near(exit.y, 0.3) else { return false }
    let shelves = store.points.filter { $0.type == .shelf }
    // Four rows from the server, optionally the fifth row in Zone B5 (BackRowLayout / database).
    let rowsY = shelves.contains { near($0.y, 1.8) } ? [1.8, 3.8, 5.8, 7.8, 9.8] : [3.8, 5.8, 7.8, 9.8]
    let expected = [1.8, 3.3, 4.8, 6.3].flatMap { x in rowsY.map { (x, $0) } }
    return shelves.count == expected.count && expected.allSatisfy { x, y in shelves.contains { near($0.x, x) && near($0.y, y) } }
}

func demoBackdropFor(_ store: Store) -> DemoMapBackdrop? {
    guard supportsDemoBackdrop(store) else { return nil }
    // Only the anchors are authoritative. Midpoint bands are a visual approximation.
    let anchors = store.zones.sorted { $0.y < $1.y }
    guard anchors.count == 5, anchors.allSatisfy({ $0.y.isFinite && (0...store.height).contains($0.y) }),
          !anchors.zipWithNext().contains(where: { $0.y >= $1.y }) else { return nil }
    let palette: [UInt32] = [0xFF546E7A, 0xFF1E88E5, 0xFF8D6E63, 0xFFFFB300, 0xFF43A047]
    let bands = anchors.enumerated().map { i, zone -> Zone in
        let top = i == 0 ? 0 : (anchors[i - 1].y + zone.y) / 2
        let bottom = i == anchors.count - 1 ? store.height : (zone.y + anchors[i + 1].y) / 2
        var band = zone
        band.color = palette[i]; band.x = 0; band.y = top; band.width = store.width; band.height = bottom - top
        band.labelX = store.width - 1.05; band.labelY = zone.y
        return band
    }
    // Each section next to its pickup point, on the increasing-y side; the centre path stays open.
    let centre = store.pointsById[store.entrancePointId]!.x
    let leftEdge = centre - 0.5, rightEdge = centre + 0.5
    let shelves = store.points.filter { $0.type == .shelf }.map { point -> MapRect in
        let left = point.x < centre ? point.x - 0.6 : max(point.x - 0.6, rightEdge)
        let right = point.x < centre ? min(point.x + 0.6, leftEdge) : point.x + 0.6
        return MapRect(x: left, y: point.y + 0.2, width: right - left, height: 0.45, label: String(point.id), front: .N)
    }
    let walls = [
        Wall(x1: 0, y1: 0, x2: leftEdge, y2: 0), Wall(x1: rightEdge, y1: 0, x2: store.width, y2: 0),
        Wall(x1: 0, y1: store.height, x2: leftEdge, y2: store.height),
        Wall(x1: rightEdge, y1: store.height, x2: store.width, y2: store.height),
        Wall(x1: 0, y1: 0, x2: 0, y2: store.height), Wall(x1: store.width, y1: 0, x2: store.width, y2: store.height),
    ]
    return DemoMapBackdrop(bands: bands, shelves: shelves, walls: walls)
}

extension Color {
    func darkened(_ factor: Double = 0.65) -> Color {
        let (r, g, b, a) = rgba
        return Color(.sRGB, red: r * factor, green: g * factor, blue: b * factor, opacity: a)
    }
}

/**
 * Draws the store from its data (zones, shelving, route, stops, position). Everything is placed
 * with the stored x/y metres; click a zone to set your position manually.
 */
struct StoreMapView: View {
    let store: Store
    let stops: [RouteStop]
    let position: MapPoint?
    let positionConfident: Bool
    let highlightedZoneId: String?
    let deals: [Deal]
    var onZoneTap: ((String) -> Void)? = nil

    var body: some View {
        let backdrop = demoBackdropFor(store)
        VStack(alignment: .leading, spacing: 4) {
            if backdrop != nil {
                Text("Illustrative layout · server coordinates").font(.caption2).foregroundStyle(.secondary)
            }
            TimelineView(.animation) { timeline in
                let t = timeline.date.timeIntervalSinceReferenceDate
                let pulse = 1.0 + 0.4 * sin(t * .pi / 1.2)
                Canvas { context, size in draw(&context, size, backdrop: backdrop, pulse: pulse) }
            }
            .aspectRatio(store.width / store.height, contentMode: .fit)
            .contentShape(Rectangle())
            .gesture(SpatialTapGesture().onEnded { value in tap(value.location) })
            .accessibilityLabel("Store map with your route")
        }
    }

    private func tap(_ location: CGPoint) {
        guard let onZoneTap else { return }
        // The canvas fills the frame at the store's aspect ratio; recover the scale from the tap target.
        let scale = currentScale
        guard scale > 0 else { return }
        let x = location.x / scale, y = location.y / scale
        if let zone = store.zoneAt(x, y) ?? demoBackdropFor(store)?.bands.first(where: { $0.contains(x, y) }) {
            onZoneTap(zone.id)
        } else if let nearest = store.zones.min(by: { abs($0.y - y) < abs($1.y - y) }) {
            // Server zones are anchors without an area: pick the closest one.
            onZoneTap(nearest.id)
        }
    }

    private var currentScale: Double { lastScale.value }
    @State private var lastScale = ScaleBox()

    private func draw(_ context: inout GraphicsContext, _ size: CGSize, backdrop: DemoMapBackdrop?, pulse: Double) {
        let scale = size.width / store.width
        lastScale.value = scale
        let mk = min(scale, 11)
        func p(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: x * scale, y: y * scale) }
        func p(_ point: MapPoint) -> CGPoint { p(point.x, point.y) }
        func circle(_ c: CGPoint, _ r: Double) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)) }
        func label(_ text: String, _ center: CGPoint, _ color: Color, _ fontSize: Double, bold: Bool = true, maxWidth: Double? = nil) {
            let resolved = context.resolve(Text(text).font(.system(size: fontSize, weight: bold ? .bold : .semibold)).foregroundStyle(color))
            let measured = resolved.measure(in: CGSize(width: 1000, height: 100))
            if let maxWidth, measured.width > maxWidth { return }
            context.draw(resolved, at: center, anchor: .center)
        }

        // Floor
        context.fill(Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 12), with: .color(.fcSurfaceVariant))

        // Bands are inferred from the zone anchors, not measured BLE coverage.
        for band in backdrop?.bands ?? [] {
            context.fill(Path(CGRect(x: band.x * scale, y: band.y * scale, width: band.width * scale, height: band.height * scale)),
                         with: .color(Color(argb: band.color).opacity(band.id == highlightedZoneId ? 0.30 : 0.12)))
            if band.id == highlightedZoneId {
                context.stroke(Path(CGRect(x: band.x * scale, y: band.y * scale, width: band.width * scale, height: band.height * scale)),
                               with: .color(Color(argb: band.color)), lineWidth: 2.5)
            }
        }
        for zone in store.zones where zone.width > 0 {
            let rect = CGRect(x: zone.x * scale, y: zone.y * scale, width: zone.width * scale, height: zone.height * scale)
            context.fill(Path(rect), with: .color(Color(argb: zone.color).opacity(zone.id == highlightedZoneId ? 0.30 : 0.12)))
            if zone.id == highlightedZoneId { context.stroke(Path(rect), with: .color(Color(argb: zone.color)), lineWidth: 2.5) }
        }

        // Shelf sections (display only): zone colour, section code, thick edge on the pickup side
        for r in backdrop?.shelves ?? store.shelfUnits {
            let cx = r.x + r.width / 2, cy = r.y + r.height / 2
            let zoneColor = (backdrop?.bands.first { $0.contains(cx, cy) } ?? store.zoneAt(cx, cy)).map { Color(argb: $0.color) }
            let rect = CGRect(x: r.x * scale, y: r.y * scale, width: r.width * scale, height: r.height * scale)
            context.fill(Path(roundedRect: rect, cornerRadius: 4), with: .color(zoneColor?.opacity(0.75) ?? Color.gray.opacity(0.55)))
            context.stroke(Path(rect), with: .color(.white.opacity(0.6)), lineWidth: 1)
            if let front = r.front {
                var edge = Path()
                switch front {
                case .N: edge.move(to: CGPoint(x: rect.minX, y: rect.minY)); edge.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
                case .S: edge.move(to: CGPoint(x: rect.minX, y: rect.maxY)); edge.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
                case .W: edge.move(to: CGPoint(x: rect.minX, y: rect.minY)); edge.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
                case .E: edge.move(to: CGPoint(x: rect.maxX, y: rect.minY)); edge.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
                }
                context.stroke(edge, with: .color((zoneColor ?? .gray).darkened()), lineWidth: 3)
            }
            if let text = r.label {
                label(text, CGPoint(x: rect.midX, y: rect.midY), .white, (rect.height * 0.45).clamped(7, 11), maxWidth: rect.width)
            }
        }

        // Walls with entrance / exit openings
        for wall in backdrop?.walls ?? store.walls {
            var path = Path()
            path.move(to: p(wall.x1, wall.y1)); path.addLine(to: p(wall.x2, wall.y2))
            context.stroke(path, with: .color(.secondary), style: StrokeStyle(lineWidth: 3, lineCap: .square))
        }

        // Zone names
        for zone in backdrop?.bands ?? store.zones {
            let center: CGPoint
            if let lx = zone.labelX, let ly = zone.labelY { center = p(lx, ly) } else { center = p(zone.x + zone.width / 2, zone.y + 0.9) }
            let name = zone.name.components(separatedBy: " &").first!.components(separatedBy: ",").first!
            if backdrop != nil {
                label(name, center, .primary, (scale * 0.75).clamped(8, 12))
            } else {
                // Server zones without an area: name beside the beacon anchor.
                label(name, CGPoint(x: center.x + mk * 2.6, y: center.y), Color.secondary, (scale * 0.6).clamped(8, 11))
            }
        }

        // Entrance / checkout: label beside the point, on the side with more room
        func beside(_ point: MapPoint) -> CGPoint { p(point.x + (point.x + 1.5 <= store.width - 0.3 ? 1.5 : -1.5), point.y) }
        if let e = store.pointsById[store.entrancePointId] { label("IN ↑", beside(e), .fcPrimary, 11) }
        if let c = store.pointsById[store.checkoutPointId] { label("EXIT", beside(c), .secondary, 9) }

        // Beacons (fixed radio points)
        for beacon in store.points where beacon.type == .beacon {
            context.fill(circle(p(beacon), mk * 0.6), with: .color(Color.positionBlue.opacity(0.18)))
            context.stroke(circle(p(beacon), mk * 0.32), with: .color(.gray), lineWidth: 2)
            context.fill(circle(p(beacon), mk * 0.12), with: .color(.gray))
        }

        // Route: next leg bold, later legs lighter and dashed
        for (index, stop) in stops.enumerated() where stop.pathFromPrevious.count >= 2 {
            var path = Path()
            path.move(to: p(stop.pathFromPrevious[0]))
            stop.pathFromPrevious.dropFirst().forEach { path.addLine(to: p($0)) }
            context.stroke(path, with: .color(index == 0 ? Color.fcPrimary : Color.fcPrimary.opacity(0.35)),
                           style: StrokeStyle(lineWidth: index == 0 ? mk * 0.45 : mk * 0.28, lineCap: .round, lineJoin: .round,
                                              dash: index == 0 ? [] : [14, 10]))
        }

        // Deals on the route
        for deal in deals {
            guard let shelf = store.pointsById[deal.product.shelfPointId] else { continue }
            let c = CGPoint(x: p(shelf).x + mk * 0.9, y: p(shelf).y - mk * 0.9)
            context.fill(circle(c, mk * 0.45), with: .color(.dealOrange))
            label("%", c, .white, 9)
        }

        // Stops: numbered, the next one emphasised
        for (index, stop) in stops.enumerated() {
            let c = p(stop.point)
            let radius = mk * (index == 0 ? 0.85 : 0.65)
            if index == 0 { context.fill(circle(c, radius * 1.35), with: .color(.fcAmber)) }
            context.fill(circle(c, radius), with: .color(stop.isCheckout ? Color.fcSecondary : Color.fcPrimary))
            label(stop.isCheckout ? "€" : "\(index + 1)", c, .white, (radius * 1.1).clamped(7, 14))
        }

        // Customer position
        if let position {
            let c = p(position)
            let base = mk * 0.6
            context.fill(circle(c, base * (positionConfident ? 1.8 : 3.2) * pulse),
                         with: .color(Color.positionBlue.opacity(positionConfident ? 0.25 : 0.12)))
            context.fill(circle(c, base * 1.25), with: .color(.white))
            context.fill(circle(c, base), with: .color(positionConfident ? Color.positionBlue : .gray))
        }
    }
}

/// Holds the last drawing scale so a click can be turned back into store metres.
final class ScaleBox: @unchecked Sendable { var value: Double = 0 }
