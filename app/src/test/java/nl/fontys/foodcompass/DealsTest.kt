package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DealsTest {
    private val store = TestData.store
    private val recommender = NearExpiryRecommender(store, TestData.today)

    @Test
    fun `near expiry discounted batch is found and priced`() {
        val deal = recommender.dealFor(TestData.productId("Milk"))
        assertNotNull(deal)
        assertEquals(30, deal!!.discountPercent)
        assertEquals(0.81, deal.discountedPrice, 0.001)
        assertNull(recommender.dealFor(TestData.productId("Salt")))
    }

    @Test
    fun `discounted substitute is suggested as alternative`() {
        val alternatives = recommender.alternativesFor(listOf(ShoppingItem(TestData.productId("Lettuce"))))
        assertEquals("Spinach", alternatives.single().deal.product.name)
    }

    @Test
    fun `batches outside the window are not deals`() {
        val later = NearExpiryRecommender(store, TestData.today.plusDays(10))
        assertTrue(later.allDeals().isEmpty())
    }
}
