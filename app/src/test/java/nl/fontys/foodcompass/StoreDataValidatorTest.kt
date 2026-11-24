package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreDataValidatorTest {

    @Test
    fun `demo store data has no quality issues`() {
        assertEquals(emptyList<String>(), StoreDataValidator.validate(TestData.store))
    }

    @Test
    fun `demo store meets the project goal of at least ten products in three or more zones`() {
        assertTrue(TestData.store.products.size >= 10)
        assertTrue(TestData.store.zones.size >= 3)
        assertTrue(TestData.store.beacons.size in 3..5)
    }

    @Test
    fun `missing location and duplicate id are reported`() {
        val store = TestData.store
        val broken = store.copy(
            products = store.products + store.products.first().copy(shelfPointId = 9999),
            connections = store.connections + Connection(999, store.entrancePointId, 12345, -1f),
        )
        val issues = StoreDataValidator.validate(broken)
        assertTrue(issues.any { it.startsWith("Duplicate product id") })
        assertTrue(issues.any { it.contains("has no location") })
        assertTrue(issues.any { it.contains("has an invalid distance") })
        assertTrue(issues.any { it.contains("uses an unknown point") })
    }
}
