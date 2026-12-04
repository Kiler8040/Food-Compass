import Foundation

/**
 * Which beacon zones a spot on the floor can belong to. Same logic as the Android app's ZoneMap.kt.
 *
 * The zones of the store server are only anchors (one beacon point each), and the pickup rows lie
 * exactly halfway between two beacons (rows at y 9.8 / 7.8 / 5.8 / 3.8, beacons at 10.8 / 8.8 / …).
 * In such a row both neighbouring beacons are about equally strong, so the phone may report
 * either zone. A spot therefore belongs to every zone whose beacon is not clearly further away
 * than the nearest beacon: at most [ratio] × the nearest distance + [slack] metres. RSSI falls
 * with log(distance), so 1.25 × the distance is only about 3 dB weaker – within the noise.
 *
 * Positioning uses this to avoid "corrections" that are really boundary noise: a confirmed zone
 * only moves the dot when the dot is in none of the zones that fit.
 */
struct ZoneMap: Sendable {
    static let ratio = 1.25
    static let slack = 0.2

    private struct Anchor: Sendable { let zoneId: String; let x: Double; let y: Double }
    private let anchors: [Anchor]

    init(store: Store) {
        var seen = Set<String>()
        anchors = store.beacons.compactMap { b in
            guard let p = store.pointsById[b.pointId], seen.insert(b.zoneId).inserted else { return nil }
            return Anchor(zoneId: b.zoneId, x: p.x, y: p.y)
        }
    }

    /// Zones that fit the spot (x, y); empty when the store has no beacon positions.
    func zonesAt(_ x: Double, _ y: Double) -> Set<String> {
        let distances = anchors.map { ($0.zoneId, hypot2($0.x - x, $0.y - y)) }
        guard let nearest = distances.map(\.1).min() else { return [] }
        return Set(distances.filter { $0.1 <= nearest * Self.ratio + Self.slack }.map(\.0))
    }

    /// True when the spot can be in [zoneId]. Unknown zones (no beacon position) never block.
    func fits(_ x: Double, _ y: Double, _ zoneId: String) -> Bool {
        !anchors.contains { $0.zoneId == zoneId } || zonesAt(x, y).contains(zoneId)
    }

    /**
     * Gives every point without a zone the zone of the beacon it is linked to most closely:
     * shortest walking distance over the store's connections (the server links each pickup row
     * to the beacon of its own zone), straight-line distance for points without connections.
     * Points that already have a zone are kept as they are.
     */
    static func assignZones(_ store: Store) -> Store {
        guard store.points.contains(where: { $0.zoneId == nil }) else { return store }
        let beaconPoints: [(MapPoint, String)] = store.beacons.compactMap { b in
            store.pointsById[b.pointId].map { ($0, b.zoneId) }
        }
        guard !beaconPoints.isEmpty else { return store }

        // Multi-source Dijkstra from all beacon points (the graphs are tiny: O(n²) is fine).
        var neighbours: [Int: [(Int, Double)]] = [:]
        for c in store.connections {
            neighbours[c.from, default: []].append((c.to, c.distance))
            neighbours[c.to, default: []].append((c.from, c.distance))
        }
        var distance: [Int: Double] = [:]
        var zone: [Int: String] = [:]
        for (p, z) in beaconPoints { distance[p.id] = 0; zone[p.id] = z }
        var done = Set<Int>()
        // Equal distances: lowest point id first, so a point exactly between two beacons always gets
        // the same zone (Dictionary order changes on every launch).
        while let current = distance.filter({ !done.contains($0.key) })
            .min(by: { $0.value != $1.value ? $0.value < $1.value : $0.key < $1.key }) {
            done.insert(current.key)
            for (next, length) in neighbours[current.key] ?? [] {
                let d = current.value + length
                if let old = distance[next], d >= old - 0.01 { continue }
                distance[next] = d
                zone[next] = zone[current.key]
            }
        }

        func straightLineZone(_ x: Double, _ y: Double) -> String {
            beaconPoints.min { hypot2($0.0.x - x, $0.0.y - y) < hypot2($1.0.x - x, $1.0.y - y) }!.1
        }
        return store.copy(points: store.points.map { p in
            guard p.zoneId == nil else { return p }
            return MapPoint(id: p.id, type: p.type, name: p.name, x: p.x, y: p.y,
                            zoneId: zone[p.id] ?? straightLineZone(p.x, p.y))
        })
    }
}
