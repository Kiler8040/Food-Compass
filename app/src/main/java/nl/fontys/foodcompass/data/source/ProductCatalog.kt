package nl.fontys.foodcompass.data.source

import nl.fontys.foodcompass.data.model.Store

/**
 * Product categories for the home screen ("Shop by category") and search.
 * The store server sends no category yet (null → "Uncategorized"); a category from the server
 * always wins, this table only fills the gaps.
 */
object ProductCatalog {
    const val UNCATEGORIZED = "Uncategorized"

    private val categoryByName: Map<String, String> = buildMap {
        fun group(category: String, vararg names: String) { names.forEach { put(it.lowercase(), category) } }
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
    }

    fun categoryFor(name: String): String? = categoryByName[name.trim().lowercase()]

    fun fillCategories(store: Store): Store = store.copy(
        products = store.products.map { p ->
            if (p.category.isNotBlank() && p.category != UNCATEGORIZED) p
            else p.copy(category = categoryFor(p.name) ?: UNCATEGORIZED)
        },
    )
}
