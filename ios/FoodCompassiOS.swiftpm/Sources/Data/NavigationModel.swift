import Foundation
import Observation

enum PositionSource {
    case entrance
    /// Beacon point was close to the route → dot snapped onto the route.
    case snappedToRoute
    /// Beacon point was off the route → dot on the beacon point, route recalculated.
    case beaconPoint
    /// Customer confirmed a shelf ("Picked"/"Skip").
    case stop
}

struct HandledItem: Identifiable, Hashable {
    let product: Product
    let item: ShoppingItem
    let price: Double
    var id: Int { product.id }
}

/**
 * Drives the in-store navigation (design: "Navigate and collect products" loop): keeps the
 * customer's position (beacons + snapping rule, manual zone pick, or last shelf), re-plans the
 * remaining route when the position or list changes, and tracks picked / skipped products.
 */
@MainActor
@Observable
final class NavigationModel {
    let store: Store
    @ObservationIgnored let app: AppModel
    @ObservationIgnored private let recommender: NearExpiryRecommender
    @ObservationIgnored private let planner: ShoppingRoutePlanner
    let engine: PositioningEngine
    /// Which zones each spot on the floor can belong to (rows between two beacons fit both).
    @ObservationIgnored let zoneMap: ZoneMap

    private(set) var picked: Set<Int> = []
    private(set) var skipped: Set<Int> = []
    private(set) var positionId: Int
    private(set) var positionSource: PositionSource = .entrance
    /// Walked distance so far (sum of completed legs), for the completion summary.
    private(set) var walkedMetres = 0.0
    private(set) var checkoutConfirmed = false
    /// Step tracking is on in the live view: the customer's own steps move the dot along the leg,
    /// so a zone change on the same leg must not make the dot jump to a stored point.
    @ObservationIgnored var stepTracking = false

    // Timing of the current leg (previous stop → next stop), used to learn the customer's pace.
    @ObservationIgnored private var legStartedAt = Date()
    @ObservationIgnored private var legFromPointId: Int
    @ObservationIgnored private var cachedKey: String?
    @ObservationIgnored private var cachedPlan: RoutePlan?

    init(store: Store, app: AppModel) {
        self.store = store
        self.app = app
        recommender = NearExpiryRecommender(store: store)
        planner = ShoppingRoutePlanner(store: store, recommender: recommender, pace: { [weak app] in
            MainActor.assumeIsolated { app?.pace ?? ShoppingPace() }
        })
        engine = PositioningEngine(store: store)
        zoneMap = ZoneMap(store: store)
        positionId = store.entrancePointId
        legFromPointId = store.entrancePointId
        engine.onEstimate = { [weak self] in self?.onZoneEstimate($0) }
    }

    // MARK: Derived state

    var plan: RoutePlan? {
        let handled = picked.union(skipped)
        let remaining = app.items.filter { !handled.contains($0.productId) }
        let key = "\(positionId)|\(remaining.map { "\($0.productId)x\($0.quantity)" })|\(handled.sorted())|\(app.paceLearner.samples)"
        if key != cachedKey {
            cachedPlan = planner.plan(startPointId: positionId, items: remaining, alreadyInTrolley: handled)
            cachedKey = key
        }
        return cachedPlan
    }

    var position: MapPoint? { store.pointsById[positionId] }
    var positioning: ZoneEstimate { engine.state }
    var positioningZone: Zone? { engine.state.zoneId.flatMap { store.zonesById[$0] } }
    var simulate: Bool { engine.simulate }
    var positionConfident: Bool {
        positionSource == .stop || positioning.status == .confirmed || positioning.status == .manual
    }
    var totalItems: Int { app.items.count }
    var collected: [HandledItem] { handledItems(picked) }
    var skippedItems: [HandledItem] { handledItems(skipped) }
    var handledCount: Int { app.items.filter { picked.contains($0.productId) || skipped.contains($0.productId) }.count }

    /// Every product is picked or skipped; checkout is still a separate final stop.
    var allHandled: Bool { totalItems > 0 && handledCount >= totalItems }
    var shoppingCompleted: Bool { allHandled && checkoutConfirmed }

    /// The route was recalculated from the current position with no product stops left.
    var checkoutLegReady: Bool {
        guard allHandled, let plan else { return false }
        return plan.start.id == positionId && !plan.stops.contains { !$0.isCheckout }
    }

    var nextStop: RouteStop? {
        if shoppingCompleted { return nil }
        if allHandled { return checkoutLegReady ? plan?.stops.first { $0.isCheckout } : nil }
        return plan?.stops.first { !$0.isCheckout }
    }

    var pace: ShoppingPace { app.pace }

    // MARK: Lifecycle: scan only while the route is on screen

    func onScreenVisible() {
        restartLegTimer()
        engine.start()
    }

    func onScreenHidden() { engine.stop() }
    func refreshPositioning() { engine.start() }

    func setSimulation(_ enabled: Bool) {
        if enabled, let p = position { engine.setSimulatedPosition(p.x, p.y) }
        engine.start(simulate: enabled)
    }

    // MARK: Customer actions

    /// Customer clicked a zone on the map because the signal is unclear (status Manual).
    func pickZone(_ zoneId: String) {
        engine.pickZoneManually(zoneId)
        if simulate, let p = store.beaconPointFor(zoneId).flatMap({ store.pointsById[$0] }) {
            engine.setSimulatedPosition(p.x, p.y)
        }
    }

    func pick(_ productId: Int) { handle(productId, toPicked: true) }
    func skip(_ productId: Int) { handle(productId, toPicked: false) }

    /// Undo a picked or skipped product: it goes back into the route.
    func restore(_ productId: Int) {
        checkoutConfirmed = false
        restartLegTimer()
        picked.remove(productId)
        skipped.remove(productId)
    }

    /// "Substitute": swap the product for a discounted near-expiry alternative.
    func substitute(_ alternative: Alternative) { app.replace(alternative.original.id, with: alternative.deal.product.id) }

    func addDeal(_ deal: Deal) {
        checkoutConfirmed = false
        app.add(deal.product.id)
    }

    /// Arrival is explicitly confirmed; a nearby beacon alone cannot prove checkout arrival.
    func confirmCheckout() {
        guard !checkoutConfirmed else { return }
        let handled = picked.union(skipped)
        guard !app.items.isEmpty, app.items.allSatisfy({ handled.contains($0.productId) }) else { return }
        guard let stop = nextStop, stop.isCheckout, stop.point.id == store.checkoutPointId, plan?.start.id == positionId else { return }
        checkoutConfirmed = true
        walkedMetres += stop.distanceFromPrevious
        moveTo(store.checkoutPointId, .stop)
    }

    /// Removes the collected products from the list; skipped ones stay for next time.
    func finishShopping() {
        guard checkoutConfirmed else { return }
        let handled = picked.union(skipped)
        guard app.items.allSatisfy({ handled.contains($0.productId) }) else { return }
        picked.forEach { app.remove($0) }
        picked = []
        skipped = []
        checkoutConfirmed = false
        walkedMetres = 0
        moveTo(store.entrancePointId, .entrance)
    }

    private func handle(_ productId: Int, toPicked: Bool) {
        guard !checkoutConfirmed, !picked.contains(productId), !skipped.contains(productId) else { return }
        guard let stop = plan?.stops.first(where: { $0.items.contains { $0.product.id == productId } }) else { return }
        let lastOfShelf = stop.items.allSatisfy { $0.product.id == productId || picked.contains($0.product.id) || skipped.contains($0.product.id) }
        if toPicked { picked.insert(productId) } else { skipped.insert(productId) }
        // When the last product of a shelf is handled, the customer is standing at that shelf.
        if lastOfShelf {
            moveTo(stop.point.id, .stop)
            walkedMetres += stop.distanceFromPrevious
            recordLeg(stop)
        }
    }

    /// Shelf done: walked from the previous shelf and handled its products in the measured time.
    private func recordLeg(_ stop: RouteStop) {
        let now = Date()
        let metres = planner.walkingDistance(legFromPointId, stop.point.id)
        if metres.isFinite { app.recordPace(metres: metres, products: stop.items.count, seconds: now.timeIntervalSince(legStartedAt)) }
        legStartedAt = now
        legFromPointId = stop.point.id
    }

    private func restartLegTimer() {
        legStartedAt = Date()
        legFromPointId = positionId
    }

    private func moveTo(_ pointId: Int, _ source: PositionSource) {
        positionId = pointId
        positionSource = source
        if simulate, let p = store.pointsById[pointId] { engine.setSimulatedPosition(p.x, p.y) }
    }

    /// Design 3.3, refined: forward along the leg, keep a just-confirmed shelf, else the beacon point.
    private func onZoneEstimate(_ estimate: ZoneEstimate) {
        guard !checkoutConfirmed, let zoneId = estimate.zoneId,
              estimate.status == .confirmed || estimate.status == .manual else { return }
        // Already in that zone – or in a row between this beacon and the next, where either zone fits.
        if let here = position, here.zoneId == zoneId || zoneMap.fits(here.x, here.y, zoneId) { return }
        guard let beaconPoint = store.beaconPointFor(zoneId) else { return }
        // Only the leg to the next stop: snapping onto a later leg would skip a stop.
        let legPath = (plan?.stops.first?.pathFromPrevious ?? []).map(\.id)
        // A zone the customer tapped by hand always counts; only beacon readings are held.
        guard let snap = PositionSnapper.onZoneChange(
            store, currentPointId: positionId,
            atConfirmedShelf: positionSource == .stop && estimate.status != .manual,
            beaconPointId: beaconPoint, legPath: legPath, zoneMap: zoneMap
        ) else { return }
        // On the leg being walked the steps and beacon passes place the dot; only leaving the
        // route (beacon point off the leg) still moves it and recalculates the route.
        if stepTracking && snap.snappedToRoute { return }
        positionId = snap.pointId
        positionSource = snap.snappedToRoute ? .snappedToRoute : .beaconPoint
    }

    private func handledItems(_ ids: Set<Int>) -> [HandledItem] {
        app.items.filter { ids.contains($0.productId) }.compactMap { item in
            guard let product = store.productsById[item.productId] else { return nil }
            let unit = recommender.dealFor(product.id)?.discountedPrice ?? product.price
            return HandledItem(product: product, item: item, price: unit * Double(item.quantity))
        }
    }
}
