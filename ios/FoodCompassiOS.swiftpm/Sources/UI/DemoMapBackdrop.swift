import Foundation

/**
 * Map layout of the demo store drawn from the server's own points: zone bands between the beacon
 * anchors, a shelf section next to every pickup point and walls with the entrance/exit openings.
 * Used only while the server sends no shapes of its own (shelf_units, walls, zone areas); as soon
 * as it does, those are drawn instead. Cosmetic only; never used by the route planner, positioning
 * or product lookups. Same as the Android app's DemoMapBackdrop.kt.
 */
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
    // Four or five shelf rows (the fifth row, in the Drinks & Frozen zone, now comes from the server).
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
