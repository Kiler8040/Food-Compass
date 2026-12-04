import Foundation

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
