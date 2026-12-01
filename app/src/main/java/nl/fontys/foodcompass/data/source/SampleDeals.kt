package nl.fontys.foodcompass.data.source

import nl.fontys.foodcompass.data.model.ProductBatch
import nl.fontys.foodcompass.data.model.Store
import java.time.LocalDate

/**
 * Sample near-expiry offers, used only while the store server sends no batches (expiry dates and
 * discounts). The store is then marked [Store.dealsAreSamples] and the app labels the offers as
 * "sample offers", so nobody mistakes them for real stock. As soon as the server sends batches,
 * these are not used any more.
 * Expiry dates are relative to the day the store is loaded, so the offers never go stale.
 */
object SampleDeals {
    private data class Sample(val productName: String, val discountPercent: Int, val expiresInDays: Long, val quantity: Int)

    private val samples = listOf(
        Sample("Bread", 50, 0, 4),
        Sample("Rolls", 50, 0, 6),
        Sample("Milk", 35, 1, 6),
        Sample("Bananas", 40, 1, 5),
        Sample("Lettuce", 35, 1, 3),
        Sample("Chicken", 30, 1, 4),
        Sample("Yogurt", 30, 2, 5),
        Sample("Salmon fillet", 25, 2, 3),
        Sample("Cheese", 20, 3, 4),
    )

    fun addIfMissing(store: Store, today: LocalDate = LocalDate.now()): Store {
        if (store.batches.any { it.discountPercent > 0 }) return store
        val byName = store.products.associateBy { it.name.trim().lowercase() }
        val batches = samples.mapNotNull { s ->
            val product = byName[s.productName.lowercase()] ?: return@mapNotNull null
            ProductBatch("sample-${product.id}", product.id, today.plusDays(s.expiresInDays), s.quantity, s.discountPercent)
        }
        if (batches.isEmpty()) return store
        return store.copy(batches = store.batches + batches, dealsAreSamples = true)
    }
}
