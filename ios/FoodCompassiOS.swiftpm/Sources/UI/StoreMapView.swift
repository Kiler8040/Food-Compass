import SwiftUI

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
        // Layout drawn from the server's points while the server sends no shapes of its own.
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
            // Outside every zone area (or the server sent only anchors): pick the closest one.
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
        func label(_ text: String, _ center: CGPoint, _ color: Color, _ fontSize: Double, bold: Bool = true, maxWidth: Double? = nil,
                   anchor: UnitPoint = .center) {
            let resolved = context.resolve(Text(text).font(.system(size: fontSize, weight: bold ? .bold : .semibold)).foregroundStyle(color))
            let measured = resolved.measure(in: CGSize(width: 1000, height: 100))
            if let maxWidth, measured.width > maxWidth { return }
            // Keep the whole label inside the map (long zone names near the right wall).
            let left = center.x - measured.width * anchor.x
            let shift = min(0, size.width - 4 - (left + measured.width)) + max(0, 4 - left)
            context.draw(resolved, at: CGPoint(x: center.x + shift, y: center.y), anchor: anchor)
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
        // Zone areas, as sent by the store server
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

        // Another store without shelf units: a small square at every pickup point, in its zone colour
        if backdrop == nil && store.shelfUnits.isEmpty {
            for shelf in store.points where shelf.type == .shelf {
                let color = shelf.zoneId.flatMap { store.zonesById[$0] }.map { Color(argb: $0.color) } ?? .gray
                let c = p(shelf), half = mk * 0.45
                context.fill(Path(roundedRect: CGRect(x: c.x - half, y: c.y - half, width: 2 * half, height: 2 * half), cornerRadius: 3),
                             with: .color(color.opacity(0.75)))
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
            } else if zone.width > 0 {
                label(name, center, Color(argb: zone.color).darkened(), (scale * 0.75).clamped(8, 12), maxWidth: zone.width * scale)
            } else {
                // Server zones without an area: name beside the beacon anchor.
                label(name, CGPoint(x: center.x + mk * 1.0, y: center.y), Color.secondary, (scale * 0.6).clamped(8, 11), anchor: .leading)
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
