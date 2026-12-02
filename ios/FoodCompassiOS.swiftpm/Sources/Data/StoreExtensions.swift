import Foundation

/**
 * Fifth shelf row in Zone B5 (back of the store, next to the exit).
 *
 * The server store (2026-11-24) has five beacon zones but shelves in only four of them, and no
 * product categories at all. The categories of the team's store design that have no product on
 * the server – Drinks, Fish and Frozen – are placed here, in the same pattern as the other rows:
 * four pickup points 1.5 m apart, 1 m in front of the zone's beacon, linked to the centre walkway
 * at x = 4.8. Frozen food sits closest to the exit so it stays cold.
 *
 * The same ids are proposed for the database (tools/back_row_zone_b5.sql). As soon as the server
 * has shelves in this row, or products with these names, the server data is used unchanged.
 */
enum BackRowLayout {
    static let rowY = 1.8

    private struct Pickup { let id: Int; let x: Double }
    private struct NewProduct {
        let id: Int, name: String, category: String, price: Double, unit: String, pickupId: Int, keywords: [String]
    }

    private static let pickups = [Pickup(id: 26, x: 6.3), Pickup(id: 27, x: 4.8), Pickup(id: 28, x: 3.3), Pickup(id: 29, x: 1.8)]

    private static let products = [
        NewProduct(id: 35, name: "Mineral water", category: "Drinks", price: 0.69, unit: "1.5 l", pickupId: 29, keywords: ["water", "mineral water"]),
        NewProduct(id: 36, name: "Orange juice", category: "Drinks", price: 2.39, unit: "1 l", pickupId: 29, keywords: ["orange juice", "juice"]),
        NewProduct(id: 37, name: "Cola", category: "Drinks", price: 1.79, unit: "1.5 l", pickupId: 29, keywords: ["cola", "soda"]),
        NewProduct(id: 38, name: "Salmon fillet", category: "Fish", price: 7.49, unit: "250 g", pickupId: 26, keywords: ["salmon", "salmon fillet", "fish"]),
        NewProduct(id: 39, name: "Frozen pizza", category: "Frozen", price: 3.29, unit: "1 pc", pickupId: 27, keywords: ["pizza", "frozen pizza"]),
        NewProduct(id: 40, name: "Frozen peas", category: "Frozen", price: 1.59, unit: "750 g", pickupId: 27, keywords: ["peas", "frozen peas"]),
        NewProduct(id: 41, name: "Vanilla ice cream", category: "Frozen", price: 3.99, unit: "1 l", pickupId: 28, keywords: ["ice cream", "vanilla ice cream"]),
        NewProduct(id: 42, name: "Frozen berries", category: "Frozen", price: 3.49, unit: "500 g", pickupId: 28, keywords: ["berries", "frozen berries", "blueberries"]),
    ]

    static func extend(_ store: Store) -> Store {
        guard store.id == 1, store.name == "Demo Store", !store.connections.isEmpty else { return store }
        let shelves = store.points.filter { $0.type == .shelf }
        // Only the known server layout: four full rows, nothing behind the last one yet.
        let rows = Set(shelves.map(\.y))
        guard rows.count == 4, [3.8, 5.8, 7.8, 9.8].allSatisfy({ y in rows.contains { abs($0 - y) < 0.01 } }) else { return store }
        guard !shelves.contains(where: { $0.y < 3.3 }) else { return store }
        guard !pickups.contains(where: { store.pointsById[$0.id] != nil }) else { return store }
        let names = Set(store.products.map { $0.name.lowercased() })
        guard !products.contains(where: { names.contains($0.name.lowercased()) || store.productsById[$0.id] != nil }) else { return store }

        // The zone's beacon point (Zone B5, x 4.5 / y 2.8 on the server) joins the row to the centre walkway.
        guard let beaconPoint = store.beacons.compactMap({ store.pointsById[$0.pointId] })
            .filter({ $0.y < 3.3 && $0.y > rowY })
            .min(by: { abs($0.x - store.width / 2) < abs($1.x - store.width / 2) }) else { return store }

        let points = pickups.map { MapPoint(id: $0.id, type: .shelf, name: "Pickup point \($0.id)", x: $0.x, y: rowY, zoneId: beaconPoint.zoneId) }
        let centre = points.min(by: { abs($0.x - 4.8) < abs($1.x - 4.8) })!
        var connectionId = (store.connections.map(\.id).max() ?? 0) + 1
        func link(_ a: MapPoint, _ b: MapPoint) -> Connection {
            defer { connectionId += 1 }
            return Connection(id: connectionId, from: a.id, to: b.id, distance: hypot2(a.x - b.x, a.y - b.y))
        }
        var connections = [link(beaconPoint, centre)]
        for (a, b) in points.zipWithNext() { connections.append(link(a, b)) }

        return store.copy(
            points: store.points + points,
            connections: store.connections + connections,
            products: store.products + products.map {
                Product(id: $0.id, name: $0.name, category: $0.category, price: $0.price, unit: $0.unit,
                        shelfPointId: $0.pickupId, keywords: $0.keywords, pairsWith: [])
            }
        )
    }
}

/**
 * Completes a store graph that has aisles but no walkways around them.
 *
 * The store server only connects each row of pickup points to the centre walkway through one
 * point, so every aisle is a dead end. Real aisles are open at both ends, so when the store data
 * has no walkway junctions at all, this adds a walkway along the left and right side of the shelf
 * rows (only where there is at least [minCorridor] metres of floor), connected to the end of
 * every row and to the cross aisles in front of and behind the rows.
 * Each row is also joined to the aisle on its other side: the server links a row's middle pickup
 * point only to the beacon in front of it, so walking deeper into the store went back to that
 * beacon first (9 → 3 → 4 → 14 instead of 9 → 4 → 14).
 * Stores that model their own walkways (any JUNCTION point) are returned unchanged.
 */
enum AisleWalkways {
    static let idBase = 9000
    static let minCorridor = 0.8
    /// How far the aisle point on the other side may be from the exact mirror position.
    static let mirrorTolerance = 0.3

    static func complete(_ store: Store) -> Store {
        // Stores that model their own side walkways (a junction beside the shelf rows) stay as they
        // are. Junctions between the row ends – e.g. the old beacon points on the centre walkway after
        // tools/move_beacons_into_aisles.sql – do not count.
        if store.connections.isEmpty || hasSideWalkways(store) { return store }
        return addWalkways(linkBothAisles(store))
    }

    private static func hasSideWalkways(_ store: Store) -> Bool {
        let shelves = store.points.filter { $0.type == .shelf }
        guard let minX = shelves.map(\.x).min(), let maxX = shelves.map(\.x).max() else {
            return store.points.contains { $0.type == .junction }
        }
        return store.points.contains { $0.type == .junction && ($0.x < minX - 0.3 || $0.x > maxX + 0.3) }
    }

    /// For every link between a pickup point and an aisle point in front of or behind it, adds the
    /// mirrored link to the aisle point on the other side of the row, when such a point exists.
    static func linkBothAisles(_ store: Store) -> Store {
        var existing = Set(store.connections.map { Set([$0.from, $0.to]) })
        let aislePoints = store.points.filter { $0.type != .shelf }
        var nextConnectionId = max(idBase, (store.connections.map(\.id).max() ?? 0) + 1)
        var added: [Connection] = []
        for c in store.connections {
            guard let a = store.pointsById[c.from], let b = store.pointsById[c.to] else { continue }
            let shelf: MapPoint, aisle: MapPoint
            if a.type == .shelf && b.type != .shelf { (shelf, aisle) = (a, b) }
            else if b.type == .shelf && a.type != .shelf { (shelf, aisle) = (b, a) }
            else { continue }
            // Only links that cross into the aisle in front/behind, not along the row.
            if abs(aisle.y - shelf.y) < 0.5 || abs(aisle.x - shelf.x) > abs(aisle.y - shelf.y) { continue }
            let mirrorY = 2 * shelf.y - aisle.y
            guard let other = aislePoints
                .filter({ $0.id != aisle.id && hypot2($0.x - aisle.x, $0.y - mirrorY) <= mirrorTolerance })
                .min(by: { hypot2($0.x - aisle.x, $0.y - mirrorY) < hypot2($1.x - aisle.x, $1.y - mirrorY) })
            else { continue }
            guard existing.insert(Set([shelf.id, other.id])).inserted else { continue }
            added.append(Connection(id: nextConnectionId, from: shelf.id, to: other.id,
                                    distance: hypot2(shelf.x - other.x, shelf.y - other.y)))
            nextConnectionId += 1
        }
        return added.isEmpty ? store : store.copy(connections: store.connections + added)
    }

    private static func addWalkways(_ store: Store) -> Store {
        let shelfPoints: [MapPoint] = store.points.filter { $0.type == .shelf }
        let grouped: [Int: [MapPoint]] = Dictionary(grouping: shelfPoints, by: { Int(($0.y * 10).rounded()) })
        var rows: [[MapPoint]] = []
        for row in grouped.values where row.count >= 2 {
            rows.append(row.sorted { $0.x < $1.x })
        }
        rows.sort { $0[0].y < $1[0].y }
        guard rows.count >= 2 else { return store }

        // Half the distance between neighbouring pickup points ≈ half a shelf section.
        let gaps = rows.flatMap { row in row.zipWithNext().map { $1.x - $0.x } }.filter { $0 > 0.1 }.sorted()
        let half = (gaps[safe: gaps.count / 2] ?? 1.5) / 2
        let leftEdge = rows.map { $0.first!.x }.min()! - half
        let rightEdge = rows.map { $0.last!.x }.max()! + half

        let connected = Set(store.connections.flatMap { [$0.from, $0.to] })
        let anchors = store.points.filter { $0.type != .shelf && connected.contains($0.id) }
        let backRowY = rows.first![0].y
        let frontRowY = rows.last![0].y
        let back = anchors.filter { $0.y < backRowY - 0.3 }.max { $0.y < $1.y }
        let front = anchors.filter { $0.y > frontRowY + 0.3 }.min { $0.y < $1.y }

        var newPoints: [MapPoint] = []
        var newConnections: [Connection] = []
        var nextId = max(idBase, (store.points.map(\.id).max() ?? 0) + 1)
        var nextConnectionId = max(idBase, (store.connections.map(\.id).max() ?? 0) + 1)

        func connect(_ a: MapPoint, _ b: MapPoint) {
            newConnections.append(Connection(id: nextConnectionId, from: a.id, to: b.id, distance: hypot2(a.x - b.x, a.y - b.y)))
            nextConnectionId += 1
        }
        func newPoint(_ name: String, _ x: Double, _ y: Double, _ zone: String?) -> MapPoint {
            defer { nextId += 1 }
            return MapPoint(id: nextId, type: .junction, name: name, x: x, y: y, zoneId: zone)
        }

        func addSide(_ name: String, _ x: Double, _ rowEnd: ([MapPoint]) -> MapPoint) {
            var chain: [(MapPoint, MapPoint?)] = [] // walkway point → point it joins
            if let back { chain.append((newPoint("\(name) walkway – back", x, back.y, back.zoneId), back)) }
            for (i, row) in rows.enumerated() {
                let end = rowEnd(row)
                chain.append((newPoint("\(name) walkway – aisle \(i + 1)", x, end.y, end.zoneId), end))
            }
            if let front { chain.append((newPoint("\(name) walkway – front", x, front.y, front.zoneId), front)) }
            for (walkway, joins) in chain {
                newPoints.append(walkway)
                if let joins { connect(walkway, joins) }
            }
            for (a, b) in chain.map(\.0).zipWithNext() { connect(a, b) }
        }

        if leftEdge >= minCorridor { addSide("Left", leftEdge / 2) { $0.first! } }
        if store.width - rightEdge >= minCorridor { addSide("Right", (rightEdge + store.width) / 2) { $0.last! } }
        if newPoints.isEmpty { return store }
        return store.copy(points: store.points + newPoints, connections: store.connections + newConnections)
    }
}

/// Data quality checks from the Analysis document plus graph checks that would break navigation.
enum StoreDataValidator {
    static func validate(_ store: Store, checkNavigation: Bool = true) -> [String] {
        var issues: [String] = []
        func duplicates<T: Hashable>(_ values: [T]) -> [T] {
            Dictionary(grouping: values, by: { $0 }).filter { $0.value.count > 1 }.map(\.key)
        }
        duplicates(store.points.map(\.id)).forEach { issues.append("Duplicate point id \($0)") }
        duplicates(store.products.map(\.id)).forEach { issues.append("Duplicate product id \($0)") }
        duplicates(store.connections.map(\.id)).forEach { issues.append("Duplicate connection id \($0)") }
        duplicates(store.batches.map(\.id)).forEach { issues.append("Duplicate batch id \($0)") }
        duplicates(store.beacons.map(\.key)).forEach { issues.append("Duplicate beacon \($0)") }
        duplicates(store.beacons.map(\.id)).forEach { issues.append("Duplicate beacon id \($0)") }

        for p in store.products {
            if let shelf = store.pointsById[p.shelfPointId] {
                if shelf.type != .shelf { issues.append("Product \(p.id) '\(p.name)' is placed on a \(shelf.type.rawValue), not a shelf") }
            } else {
                issues.append("Product \(p.id) '\(p.name)' has no location (point \(p.shelfPointId) missing)")
            }
            if p.price < 0 { issues.append("Product \(p.id) has a negative price") }
            p.pairsWith.filter { store.productsById[$0] == nil }.forEach { issues.append("Product \(p.id) pairs with unknown product \($0)") }
            p.substitutes.filter { store.productsById[$0] == nil }.forEach { issues.append("Product \(p.id) has unknown substitute \($0)") }
        }
        for b in store.batches {
            if store.productsById[b.productId] == nil { issues.append("Batch \(b.id) belongs to unknown product \(b.productId)") }
            if b.quantity < 0 { issues.append("Batch \(b.id) has an invalid quantity \(b.quantity)") }
            if !(0...100).contains(b.discountPercent) { issues.append("Batch \(b.id) has an invalid discount \(b.discountPercent)%") }
        }
        for c in store.connections {
            if store.pointsById[c.from] == nil || store.pointsById[c.to] == nil { issues.append("Connection \(c.id) uses an unknown point") }
            if !c.distance.isFinite || c.distance <= 0 { issues.append("Connection \(c.id) has an invalid distance") }
        }
        for b in store.beacons {
            if store.zonesById[b.zoneId] == nil { issues.append("Beacon \(b.minor) points to unknown zone \(b.zoneId)") }
            if let point = store.pointsById[b.pointId] {
                if point.type != .beacon { issues.append("Beacon \(b.minor) is installed at a \(point.type.rawValue) point, expected BEACON") }
            } else {
                issues.append("Beacon \(b.minor) is installed at unknown point \(b.pointId)")
            }
            if b.major != store.beaconMajor { issues.append("Beacon \(b.minor) has major \(b.major), store expects \(store.beaconMajor)") }
        }
        if checkNavigation { issues += navigationIssues(store) }
        return issues
    }

    /// Missing routes must not prevent shopping, but must prevent navigation.
    static func navigationIssues(_ store: Store) -> [String] {
        if store.connections.isEmpty { return ["No navigation connections supplied by the store"] }
        let reachable = StoreGraph(store.connections).shortestPaths(from: store.entrancePointId).distance
        return store.points
            .filter { ($0.type == .shelf || $0.type == .checkout || $0.type == .beacon) && reachable[$0.id] == nil }
            .map { "Point \($0.id) '\($0.name)' cannot be reached from the entrance" }
    }
}
