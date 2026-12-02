import Foundation
import Observation

enum StoreState {
    case loading
    case ready(Store, StoreSource)
    case failed(String)
}

/**
 * Shared app state: the store (loaded once), the customer's shopping list and learned pace.
 * The list and pace are kept on this Mac only (no account, no personal data leaves the device).
 */
@MainActor
@Observable
final class AppModel {
    private(set) var storeState: StoreState = .loading
    private(set) var items: [ShoppingItem] = []
    private(set) var paceLearner = PaceLearner()

    var pace: ShoppingPace { paceLearner.pace() }

    @ObservationIgnored private let defaults = UserDefaults.standard
    @ObservationIgnored private let listKey = "shopping_list_server_\(ServerConfig.storeId)"
    @ObservationIgnored private let paceKey = "shopping_pace_v1"

    init() {
        if let data = defaults.data(forKey: listKey), let saved = try? JSONDecoder().decode([ShoppingItem].self, from: data) {
            items = saved
        }
        if let data = defaults.data(forKey: paceKey), let saved = try? JSONDecoder().decode(PaceLearner.self, from: data) {
            paceLearner = saved
        }
    }

    // MARK: Store

    var store: Store? {
        if case .ready(let store, _) = storeState { return store }
        return nil
    }

    var storeSource: StoreSource? {
        if case .ready(_, let source) = storeState { return source }
        return nil
    }

    func loadStore(force: Bool = false) async {
        if !force, store != nil { return }
        storeState = .loading
        do {
            let (raw, source) = try await StoreLoader.load()
            // Zone B5 gets its shelf row before the side walkways are added (see BackRowLayout / AisleWalkways).
            // Categories and near-expiry offers are only added where the server sends none.
            // Points the server sends without a zone get the zone of their beacon (ZoneMap), before
            // the walkways are added (they copy the zone of the row they join) and once more after.
            let zoned = ZoneMap.assignZones(BackRowLayout.extend(raw))
            let store = SampleDeals.addIfMissing(ProductCatalog.fillCategories(ZoneMap.assignZones(AisleWalkways.complete(zoned))))
            StoreDataValidator.validate(store).forEach { NSLog("Data quality: \($0)") }
            storeState = .ready(store, source)
        } catch {
            storeState = .failed(error.localizedDescription)
        }
    }

    // MARK: Shopping list

    func add(_ productId: Int, quantity: Int = 1, note: String? = nil, recipeAmounts: [String] = []) {
        mutate { list in
            if let i = list.firstIndex(where: { $0.productId == productId }) {
                list[i].quantity += quantity
                list[i].note = Self.mergeNotes(list[i].note, note)
                list[i].recipeAmounts += recipeAmounts
            } else {
                list.append(ShoppingItem(productId: productId, quantity: quantity, note: note, recipeAmounts: recipeAmounts))
            }
        }
    }

    func setQuantity(_ productId: Int, _ quantity: Int) {
        mutate { list in
            if quantity <= 0 { list.removeAll { $0.productId == productId } }
            else if let i = list.firstIndex(where: { $0.productId == productId }) { list[i].quantity = quantity }
        }
    }

    func remove(_ productId: Int) { mutate { $0.removeAll { $0.productId == productId } } }

    /// Replace a product by an alternative (e.g. a discounted near-expiry product), keeping quantity.
    func replace(_ oldProductId: Int, with newProductId: Int) {
        mutate { list in
            guard let old = list.first(where: { $0.productId == oldProductId }) else { return }
            list.removeAll { $0.productId == oldProductId }
            if !list.contains(where: { $0.productId == newProductId }) {
                var moved = old
                moved.productId = newProductId
                list.append(moved)
            }
        }
    }

    func clear() { mutate { $0.removeAll() } }

    func quantity(of productId: Int) -> Int { items.first { $0.productId == productId }?.quantity ?? 0 }

    private func mutate(_ block: (inout [ShoppingItem]) -> Void) {
        var copy = items
        block(&copy)
        items = copy
        if let data = try? JSONEncoder().encode(copy) { defaults.set(data, forKey: listKey) }
    }

    private static func mergeNotes(_ a: String?, _ b: String?) -> String? {
        guard let a, !a.trimmingCharacters(in: .whitespaces).isEmpty else { return b }
        guard let b, !b.trimmingCharacters(in: .whitespaces).isEmpty, !a.contains(b) else { return a }
        return "\(a) · \(b)"
    }

    // MARK: Pace

    /// One completed stop: walked [metres] from the previous stop, handled [products] there in [seconds].
    func recordPace(metres: Double, products: Int, seconds: Double) {
        let updated = paceLearner.record(metres: metres, products: products, seconds: seconds)
        guard updated != paceLearner else { return }
        paceLearner = updated
        if let data = try? JSONEncoder().encode(updated) { defaults.set(data, forKey: paceKey) }
    }
}
