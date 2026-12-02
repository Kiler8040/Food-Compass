import Foundation

/**
 * Product categories for the home screen ("Shop by category") and search. The store server sends
 * no category yet (nil → "Uncategorized"); a category from the server always wins, this table only
 * fills the gaps. Same table as the Android app's ProductCatalog.kt.
 */
enum ProductCatalog {
    static let uncategorized = "Uncategorized"

    private static let categoryByName: [String: String] = {
        var map: [String: String] = [:]
        func group(_ category: String, _ names: String...) { names.forEach { map[$0.lowercased()] = category } }
        group("Dairy", "Milk", "Yogurt", "Butter", "Cheese")
        group("Eggs", "Eggs")
        group("Bakery", "Bread", "Rolls")
        group("Meat", "Bacon", "Chicken", "Beef")
        group("Fruit", "Apples", "Bananas")
        group("Vegetables", "Tomatoes", "Cucumbers", "Potatoes", "Onions", "Carrots", "Lettuce")
        group("Pasta & Rice", "Pasta", "Rice")
        group("Sauces & Oil", "Tomato sauce", "Olive oil")
        group("Breakfast", "Cereal", "Oats")
        group("Hot drinks", "Coffee", "Tea")
        group("Baking & Spices", "Sugar", "Flour", "Salt", "Pepper")
        group("Sweets", "Chocolate", "Cookies")
        return map
    }()

    static func category(for name: String) -> String? {
        categoryByName[name.trimmingCharacters(in: .whitespaces).lowercased()]
    }

    static func fillCategories(_ store: Store) -> Store {
        store.copy(products: store.products.map { p in
            if !p.category.isEmpty && p.category != uncategorized { return p }
            return Product(id: p.id, name: p.name, category: category(for: p.name) ?? uncategorized, price: p.price,
                           unit: p.unit, shelfPointId: p.shelfPointId, keywords: p.keywords, pairsWith: p.pairsWith,
                           substitutes: p.substitutes)
        })
    }
}

/**
 * Sample near-expiry offers, used only while the store server sends no batches (expiry dates and
 * discounts). The store is then marked [Store.dealsAreSamples] and the app labels the offers as
 * "sample offers", so nobody mistakes them for real stock. As soon as the server sends batches,
 * these are not used any more. Expiry dates are relative to the day the store is loaded.
 * Same offers as the Android app's SampleDeals.kt.
 */
enum SampleDeals {
    private static let samples: [(name: String, discount: Int, days: Int, quantity: Int)] = [
        ("Bread", 50, 0, 4),
        ("Rolls", 50, 0, 6),
        ("Milk", 35, 1, 6),
        ("Bananas", 40, 1, 5),
        ("Lettuce", 35, 1, 3),
        ("Chicken", 30, 1, 4),
        ("Yogurt", 30, 2, 5),
        ("Salmon fillet", 25, 2, 3),
        ("Cheese", 20, 3, 4),
    ]

    static func addIfMissing(_ store: Store, today: Date = Date()) -> Store {
        if store.batches.contains(where: { $0.discountPercent > 0 }) { return store }
        let byName = Dictionary(store.products.map { ($0.name.trimmingCharacters(in: .whitespaces).lowercased(), $0) },
                                uniquingKeysWith: { a, _ in a })
        let start = Calendar.current.startOfDay(for: today)
        let batches: [ProductBatch] = samples.compactMap { s in
            guard let product = byName[s.name.lowercased()],
                  let expiry = Calendar.current.date(byAdding: .day, value: s.days, to: start) else { return nil }
            return ProductBatch(id: "sample-\(product.id)", productId: product.id, expiryDate: expiry,
                                quantity: s.quantity, discountPercent: s.discount)
        }
        if batches.isEmpty { return store }
        return store.copy(batches: store.batches + batches, dealsAreSamples: true)
    }
}
