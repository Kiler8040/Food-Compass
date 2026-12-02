import Foundation

// MARK: - Pace

/// How fast this customer shops: seconds per walked metre and seconds per product picked.
struct ShoppingPace: Equatable {
    static let defaultSecondsPerMetre = 1 / 0.9   // 0.9 m/s: walking with a trolley
    static let defaultSecondsPerProduct = 20.0

    var secondsPerMetre = defaultSecondsPerMetre
    var secondsPerProduct = defaultSecondsPerProduct
    /// Number of measured stops behind these values (0 = defaults).
    var samples = 0
}

/**
 * Learns [ShoppingPace] from measured legs (walk to the next shelf + picking there), modelled as
 * `seconds = secondsPerMetre × metres + secondsPerProduct × products`. A small ridge regression:
 * the default pace is a prior worth [priorLegs] typical legs, older legs fade out ([forget]).
 * Implausible measurements (app in background, faster than 3 m/s, over 10 minutes) are ignored.
 */
struct PaceLearner: Codable, Equatable {
    var sumDD = 0.0, sumDN = 0.0, sumNN = 0.0, sumDT = 0.0, sumNT = 0.0
    var samples = 0

    static let priorLegs = 2.0, typicalMetres = 6.0, forget = 0.85
    static let minSecondsPerMetre = 0.5, maxSecondsPerMetre = 3.0
    static let minSecondsPerProduct = 3.0, maxSecondsPerProduct = 120.0

    static func accepts(metres: Double, products: Int, seconds: Double) -> Bool {
        products >= 1 && metres >= 0 && (2...600).contains(seconds) && seconds >= metres / 3
    }

    func record(metres: Double, products: Int, seconds: Double) -> PaceLearner {
        guard Self.accepts(metres: metres, products: products, seconds: seconds) else { return self }
        let d = metres, n = Double(products), t = seconds, f = Self.forget
        return PaceLearner(sumDD: sumDD * f + d * d, sumDN: sumDN * f + d * n, sumNN: sumNN * f + n * n,
                           sumDT: sumDT * f + d * t, sumNT: sumNT * f + n * t, samples: samples + 1)
    }

    func pace() -> ShoppingPace {
        if samples == 0 { return ShoppingPace() }
        let a0 = ShoppingPace.defaultSecondsPerMetre, p0 = ShoppingPace.defaultSecondsPerProduct
        let lambdaA = Self.priorLegs * Self.typicalMetres * Self.typicalMetres
        let lambdaP = Self.priorLegs
        let m11 = sumDD + lambdaA, m12 = sumDN, m22 = sumNN + lambdaP
        let r1 = sumDT + lambdaA * a0, r2 = sumNT + lambdaP * p0
        let det = m11 * m22 - m12 * m12
        if abs(det) < 1e-9 { return ShoppingPace(samples: samples) }
        let a = ((r1 * m22 - m12 * r2) / det).clamped(Self.minSecondsPerMetre, Self.maxSecondsPerMetre)
        let p = ((m11 * r2 - m12 * r1) / det).clamped(Self.minSecondsPerProduct, Self.maxSecondsPerProduct)
        return ShoppingPace(secondsPerMetre: a, secondsPerProduct: p, samples: samples)
    }
}

/// Time to collect the remaining products and reach the checkout: walking + picking (no queue).
enum ShoppingTimeEstimator {
    static let secondsPerExtraUnit = 4.0

    static func estimateSeconds(_ distanceMetres: Double, _ items: [ShoppingItem], _ pace: ShoppingPace = ShoppingPace()) -> Int {
        let walking = distanceMetres * pace.secondsPerMetre
        let picking = items.reduce(0.0) { $0 + pace.secondsPerProduct + Double(max(0, $1.quantity - 1)) * secondsPerExtraUnit }
        return Int(walking + picking)
    }
}

// MARK: - Near-expiry deals (SDG 12.3)

/// A discounted batch that expires soon.
struct Deal: Hashable {
    let product: Product
    let batch: ProductBatch
    let daysLeft: Int

    var discountPercent: Int { batch.discountPercent }
    var discountedPrice: Double { (product.price * Double(100 - discountPercent)).rounded() / 100 }
    var expiryLabel: String {
        switch daysLeft {
        case 0: return "expires today"
        case 1: return "expires tomorrow"
        default: return "expires in \(daysLeft) days"
        }
    }
}

/// "Take the discounted [deal] instead of [original]."
struct Alternative: Hashable {
    let original: Product
    let deal: Deal
}

/// Finds near-expiry discounted products for the list, as substitutes and along the walked path.
struct NearExpiryRecommender {
    static let defaultWindowDays = 3
    private let store: Store
    private let dealsByProduct: [Int: Deal]

    init(store: Store, today: Date = Date(), windowDays: Int = defaultWindowDays) {
        self.store = store
        let calendar = Calendar.current
        let start = calendar.startOfDay(for: today)
        var best: [Int: Deal] = [:]
        for batch in store.batches where batch.discountPercent > 0 && batch.quantity > 0 {
            let days = calendar.dateComponents([.day], from: start, to: calendar.startOfDay(for: batch.expiryDate)).day ?? -1
            guard let product = store.productsById[batch.productId], (0...windowDays).contains(days) else { continue }
            let deal = Deal(product: product, batch: batch, daysLeft: days)
            if let current = best[product.id] {
                if deal.discountPercent > current.discountPercent ||
                    (deal.discountPercent == current.discountPercent && deal.daysLeft < current.daysLeft) { best[product.id] = deal }
            } else { best[product.id] = deal }
        }
        dealsByProduct = best
    }

    func dealFor(_ productId: Int) -> Deal? { dealsByProduct[productId] }

    func allDeals() -> [Deal] {
        dealsByProduct.values.sorted { $0.discountPercent != $1.discountPercent ? $0.discountPercent > $1.discountPercent : $0.daysLeft < $1.daysLeft }
    }

    func alternativesFor(_ items: [ShoppingItem]) -> [Alternative] {
        let inList = Set(items.map(\.productId))
        return items.compactMap { item in
            guard dealFor(item.productId) == nil, let original = store.productsById[item.productId] else { return nil }
            return original.substitutes.filter { !inList.contains($0) }.compactMap(dealFor)
                .max { $0.discountPercent < $1.discountPercent }
                .map { Alternative(original: original, deal: $0) }
        }
    }

    func dealsAlongPath(_ pathPointIds: [Int], excluding: Set<Int>) -> [Deal] {
        let onPath = Set(pathPointIds)
        return allDeals().filter { onPath.contains($0.product.shelfPointId) && !excluding.contains($0.product.id) }
    }
}

// MARK: - Route plan

struct StopItem: Hashable {
    let product: Product
    let item: ShoppingItem
    let deal: Deal?
}

/// One place where the customer stops: a shelf with one or more products, or the checkout.
struct RouteStop: Hashable {
    let point: MapPoint
    let zone: Zone?
    let items: [StopItem]
    let distanceFromPrevious: Double
    /// Points walked from the previous stop (or start) to this stop.
    let pathFromPrevious: [MapPoint]
    let directions: String

    var isCheckout: Bool { point.type == .checkout }
}

/// Proof for project goal 2: the optimized order is shorter than a simple aisle-by-aisle walk.
struct RouteComparison {
    let optimizedMetres: Double
    let aisleByAisleMetres: Double
    let listOrderMetres: Double
    let aisleByAisleOrderDiffers: Bool

    var savedVsAisleMetres: Double { max(0, aisleByAisleMetres - optimizedMetres) }
    var savedVsAislePercent: Int { aisleByAisleMetres <= 0 ? 0 : Int(savedVsAisleMetres / aisleByAisleMetres * 100) }
}

struct RoutePlan {
    let start: MapPoint
    let stops: [RouteStop]
    let totalMetres: Double
    let estimatedSeconds: Int
    let comparison: RouteComparison
    let dealsOnRoute: [Deal]
    let alternatives: [Alternative]
    /// Products whose shelf cannot be reached.
    let unavailable: [Product]
}

/// Optimized stop order → step-by-step directions → near-expiry suggestions → time estimate.
final class ShoppingRoutePlanner {
    private let store: Store
    private let recommender: NearExpiryRecommender
    private let pace: () -> ShoppingPace
    private let optimizer: RouteOptimizer

    init(store: Store, recommender: NearExpiryRecommender, pace: @escaping () -> ShoppingPace = { ShoppingPace() }) {
        self.store = store
        self.recommender = recommender
        self.pace = pace
        optimizer = RouteOptimizer(graph: StoreGraph(store.connections))
    }

    func plan(startPointId: Int, items: [ShoppingItem], endAtCheckout: Bool = true, alreadyInTrolley: Set<Int> = []) -> RoutePlan? {
        guard let start = store.pointsById[startPointId] else { return nil }
        let end = endAtCheckout ? store.checkoutPointId : nil

        let known: [(Product, ShoppingItem)] = items.compactMap { item in store.productsById[item.productId].map { ($0, item) } }
        var byShelf: [Int: [(Product, ShoppingItem)]] = [:]
        var shelfOrder: [Int] = []
        for pair in known {
            if byShelf[pair.0.shelfPointId] == nil { shelfOrder.append(pair.0.shelfPointId) }
            byShelf[pair.0.shelfPointId, default: []].append(pair)
        }

        let optimized = optimizer.optimize(start: startPointId, targets: shelfOrder, end: end)
        // Naive walk: zone after zone in the order of the store data, each from left to right
        let zoneOrder = Dictionary(store.zones.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a })
        let aisleOrder = shelfOrder.compactMap { store.pointsById[$0] }
            .sorted { a, b in
                let za = a.zoneId.flatMap { zoneOrder[$0] } ?? .max, zb = b.zoneId.flatMap { zoneOrder[$0] } ?? .max
                if za != zb { return za < zb }
                if a.x != b.x { return a.x < b.x }
                return a.y < b.y
            }
            .map(\.id)
        let aisle = optimizer.evaluate(start: startPointId, order: aisleOrder, end: end)
        let inListOrder = optimizer.evaluate(start: startPointId, order: shelfOrder, end: end)

        let stops = buildStops(start, optimized, byShelf, end)
        let listedIds = Set(known.map(\.0.id))
        let unreachable = optimized.unreachable.flatMap { (byShelf[$0] ?? []).map(\.0) }

        return RoutePlan(
            start: start, stops: stops, totalMetres: optimized.distance,
            estimatedSeconds: ShoppingTimeEstimator.estimateSeconds(optimized.distance, items, pace()),
            comparison: RouteComparison(optimizedMetres: optimized.distance, aisleByAisleMetres: aisle.distance,
                                        listOrderMetres: inListOrder.distance, aisleByAisleOrderDiffers: aisle.order != optimized.order),
            dealsOnRoute: recommender.dealsAlongPath(optimized.path, excluding: listedIds.union(alreadyInTrolley)),
            alternatives: recommender.alternativesFor(items),
            unavailable: unreachable
        )
    }

    /// Shortest walking distance between two points of the store.
    func walkingDistance(_ from: Int, _ to: Int) -> Double { optimizer.distance(from, to) }

    private func buildStops(_ start: MapPoint, _ route: OrderedRoute, _ byShelf: [Int: [(Product, ShoppingItem)]], _ end: Int?) -> [RouteStop] {
        var stopIds = route.order
        if let end, route.path.last == end { stopIds.append(end) }
        var stops: [RouteStop] = []
        var pathIndex = 0
        var previous = start
        for stopId in stopIds {
            guard let point = store.pointsById[stopId] else { continue }
            // Walk forward along the full path until we reach this stop.
            var segment = [previous]
            while pathIndex < route.path.count && route.path[pathIndex] != stopId {
                if let p = store.pointsById[route.path[pathIndex]], p.id != segment.last!.id { segment.append(p) }
                pathIndex += 1
            }
            if segment.last!.id != point.id { segment.append(point) }
            pathIndex += 1

            stops.append(RouteStop(
                point: point,
                zone: point.zoneId.flatMap { store.zonesById[$0] },
                items: (byShelf[stopId] ?? []).map { StopItem(product: $0.0, item: $0.1, deal: recommender.dealFor($0.0.id)) },
                distanceFromPrevious: optimizer.distance(previous.id, stopId),
                pathFromPrevious: segment,
                directions: DirectionsBuilder.describe(segment)
            ))
            previous = point
        }
        return stops
    }
}
