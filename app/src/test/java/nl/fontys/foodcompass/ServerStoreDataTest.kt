package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Side
import nl.fontys.foodcompass.data.source.parseServerStore
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.domain.navigation.ZoneMap
import nl.fontys.foodcompass.ui.components.categoryEmoji
import nl.fontys.foodcompass.ui.components.productIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Everything the app shows comes from the store server: zones, map, products, stock and offers. */
class ServerStoreDataTest {
    private val store = TestData.serverStore
    private val day = LocalDate.of(2026, 12, 4) // the day the fixture was exported

    @Test
    fun `zones come with their name, colour, area and label from the server`() {
        val dairy = store.zonesById.getValue("11")
        assertEquals("Dairy & Breakfast", dairy.name)
        assertEquals(0xFF43A047L, dairy.color)
        assertEquals(9f, dairy.width, 0.001f)
        assertEquals(3.2f, dairy.height, 0.001f)
        assertTrue(dairy.description!!.startsWith("Milk"))
        // Tapping the map now lands inside a zone
        assertEquals("15", store.zoneAt(2f, 1f)?.id)
    }

    @Test
    fun `shelves and walls are drawn from the server`() {
        assertEquals(20, store.shelfUnits.size)
        assertEquals(Side.N, store.shelfUnits.first().front)
        assertEquals(6, store.walls.size)
    }

    @Test
    fun `products carry category, unit, search words, substitutes and stock`() {
        val milk = store.products.first { it.name == "Milk" }
        assertEquals("Dairy", milk.category)
        assertEquals("1 l", milk.unit)
        assertEquals("🥛", productIcon(milk))
        assertTrue("whole milk" in milk.keywords)
        val lettuce = store.products.first { it.name == "Lettuce" }
        assertEquals(listOf(14), lettuce.substitutes)
        // 10 normal + 3 discounted; the 3 that expired yesterday are not counted any more
        assertEquals(13, lettuce.stock)
        assertFalse(lettuce.soldOut)
    }

    @Test
    fun `the offers are the discounted deliveries of the server, in the same order`() {
        val deals = NearExpiryRecommender(store, today = day).allDeals()
        assertEquals(9, deals.size)
        assertEquals(listOf("Bread", "Rolls"), deals.take(2).map { it.product.name }.sorted())
        val bananas = deals.first { it.product.name == "Bananas" }
        assertEquals(40, bananas.discountPercent)
        assertEquals(1.19, bananas.discountedPrice, 0.001)
        assertEquals("expires tomorrow", bananas.expiryLabel)
        assertEquals(5.62, deals.first { it.product.name == "Salmon fillet" }.discountedPrice, 0.001)
    }

    @Test
    fun `an offer disappears on the day after its expiry date, even before the server removes it`() {
        val nextDay = NearExpiryRecommender(store, today = day.plusDays(1)).allDeals().map { it.product.name }
        assertFalse("Bread" in nextDay)
        assertFalse("Rolls" in nextDay)
        assertEquals(7, nextDay.size)
    }

    @Test
    fun `a product without sellable stock is marked sold out`() {
        val json = TestData.serverJson.replace(
            Regex("(\"name\": \"Cookies\"[^}]*?\"quantity\": )\\d+"), "$10",
        )
        val cookies = parseServerStore(json, 1).products.first { it.name == "Cookies" }
        assertEquals(0, cookies.stock)
        assertTrue(cookies.soldOut)
    }

    @Test
    fun `the old server response gives no offers and no stock, and nothing is invented`() {
        val old = parseServerStore(File("src/test/resources/server/store_1_data_2026-12-04.json").readText(), 1)
        assertTrue(old.batches.isEmpty())
        assertTrue(NearExpiryRecommender(old, today = day).allDeals().isEmpty())
        assertTrue(old.products.all { it.stock == null && !it.soldOut })
        assertTrue(old.shelfUnits.isEmpty())
    }

    @Test
    fun `pictures come from the app, by product name and category, not from the server`() {
        val old = parseServerStore(File("src/test/resources/server/store_1_data_2026-12-04.json").readText(), 1)
        val pictures = old.products.associate { it.name to productIcon(it) }
        assertEquals("🍞", pictures["Bread"])
        assertEquals("🧀", pictures["Cheese"])
        assertEquals("🍪", pictures["Cookies"])
        assertEquals("🐟", pictures["Salmon fillet"])
        assertEquals("🍕", pictures["Frozen pizza"])
        assertEquals("🥕", categoryEmoji("Vegetables"))
        // Same picture for the old and the new server response
        assertEquals(pictures, store.products.associate { it.name to productIcon(it) }.filterKeys { it in pictures })
    }

    @Test
    fun `a pickup row linked to two beacons always gets the same zone`() {
        // Point 9 is linked to beacon 3 (Dairy & Breakfast) and beacon 4 (Fresh Produce), both 1.04 m
        val old = parseServerStore(File("src/test/resources/server/store_1_data_2026-12-04.json").readText(), 1)
        val zoned = ZoneMap.assignZones(old)
        assertEquals(listOf("11", "11", "11"), listOf(9, 10, 11).map { zoned.pointsById.getValue(it).zoneId })
    }
}
