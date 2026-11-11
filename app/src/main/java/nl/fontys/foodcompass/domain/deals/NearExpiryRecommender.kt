package nl.fontys.foodcompass.domain.deals

import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ProductBatch
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A discounted batch that expires soon (SDG 12.3 – reduce food waste). */
data class Deal(val product: Product, val batch: ProductBatch, val daysLeft: Int) {
    val discountPercent: Int get() = batch.discountPercent
    val discountedPrice: Double
        get() = BigDecimal.valueOf(product.price)
            .multiply(BigDecimal(100 - discountPercent))
            .divide(BigDecimal(100))
            .setScale(2, RoundingMode.HALF_UP)
            .toDouble()

    val expiryLabel: String
        get() = when (daysLeft) {
            0 -> "expires today"
            1 -> "expires tomorrow"
            else -> "expires in $daysLeft days"
        }
}

/** "Take the discounted [deal] instead of [original]." */
data class Alternative(val original: Product, val deal: Deal)

/**
 * Finds near-expiry discounted products:
 *  - a cheaper batch of a product that is already on the list,
 *  - discounted substitutes for products on the list (alternatives during route calculation),
 *  - discounted products on shelves the customer walks past anyway.
 */
class NearExpiryRecommender(
    private val store: Store,
    private val today: LocalDate = LocalDate.now(),
    private val windowDays: Int = DEFAULT_WINDOW_DAYS,
) {
    private val dealsByProduct: Map<Int, Deal> = store.batches
        .asSequence()
        .filter { it.discountPercent > 0 && it.quantity > 0 }
        .mapNotNull { batch ->
            val daysLeft = ChronoUnit.DAYS.between(today, batch.expiryDate).toInt()
            val product = store.productsById[batch.productId]
            if (product == null || daysLeft !in 0..windowDays) null else Deal(product, batch, daysLeft)
        }
        .groupBy { it.product.id }
        .mapValues { (_, deals) -> deals.maxWith(compareBy<Deal> { it.discountPercent }.thenBy { -it.daysLeft }) }

    /** Best near-expiry deal for a product, if any. */
    fun dealFor(productId: Int): Deal? = dealsByProduct[productId]

    fun allDeals(): List<Deal> =
        dealsByProduct.values.sortedWith(compareByDescending<Deal> { it.discountPercent }.thenBy { it.daysLeft })

    /** Discounted substitutes for list items that have no deal themselves. */
    fun alternativesFor(items: List<ShoppingItem>): List<Alternative> {
        val inList = items.map { it.productId }.toSet()
        return items.mapNotNull { item ->
            if (dealFor(item.productId) != null) return@mapNotNull null
            val original = store.productsById[item.productId] ?: return@mapNotNull null
            original.substitutes
                .filterNot { it in inList }
                .mapNotNull(::dealFor)
                .maxByOrNull { it.discountPercent }
                ?.let { Alternative(original, it) }
        }
    }

    /** Deals on shelves that lie on the walked path, excluding products already on the list. */
    fun dealsAlongPath(pathPointIds: Collection<Int>, excludeProductIds: Set<Int>): List<Deal> {
        val onPath = pathPointIds.toSet()
        return allDeals().filter { it.product.shelfPointId in onPath && it.product.id !in excludeProductIds }
    }

    companion object {
        /** A batch counts as "near expiry" when it expires within this many days. */
        const val DEFAULT_WINDOW_DAYS = 3
    }
}
