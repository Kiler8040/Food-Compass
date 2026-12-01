package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ProductBatch
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.source.ProductCatalog
import nl.fontys.foodcompass.data.source.SampleDeals
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SampleDealsTest {
    private val today = LocalDate.of(2026, 11, 27)

    private fun store(products: List<Product>, batches: List<ProductBatch> = emptyList()) = Store(
        id = 1, name = "Demo Store", address = "", imagePath = null, width = 9f, height = 12f,
        entrancePointId = 1, checkoutPointId = 1, beaconMajor = 1, zones = emptyList(), shelfUnits = emptyList(),
        points = listOf(MapPoint(1, PointType.ENTRANCE, "Entrance", 0f, 0f, null)), connections = emptyList(),
        products = products, batches = batches, beacons = emptyList(),
    )

    private fun product(id: Int, name: String, category: String = ProductCatalog.UNCATEGORIZED) =
        Product(id, name, category, 2.0, "", 1, emptyList(), emptyList())

    @Test
    fun `sample offers are added and marked when the server sends no batches`() {
        val result = SampleDeals.addIfMissing(store(listOf(product(1, "Milk"), product(2, "Bread"), product(3, "Salt"))), today)
        assertTrue(result.dealsAreSamples)
        assertEquals(setOf(1, 2), result.batches.map { it.productId }.toSet())
        val deals = NearExpiryRecommender(result, today).allDeals()
        assertEquals("Bread", deals.first().product.name) // 50 % off, expires today
        assertEquals(1.0, deals.first().discountedPrice, 0.001)
    }

    @Test
    fun `real discounts from the server are never replaced`() {
        val real = store(listOf(product(1, "Milk")), listOf(ProductBatch("S1", 1, today.plusDays(1), 3, 20)))
        val result = SampleDeals.addIfMissing(real, today)
        assertSame(real, result)
        assertFalse(result.dealsAreSamples)
    }

    @Test
    fun `categories are filled only where the server has none`() {
        val result = ProductCatalog.fillCategories(store(listOf(product(1, "Milk"), product(2, "Bread", "Fresh bakery"), product(3, "Mystery"))))
        assertEquals(listOf("Dairy", "Fresh bakery", ProductCatalog.UNCATEGORIZED), result.products.map { it.category })
    }
}
