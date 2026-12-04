package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.source.RemoteStoreDto
import nl.fontys.foodcompass.data.source.StoreJson
import nl.fontys.foodcompass.data.source.toDomain
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteStoreDtoTest {
    @Test
    fun `server data loads without fabricated routes or demo IDs`() {
        val json = """
            {
              "_missing":["navigation_connection"],
              "store":{"store_id":1,"name":"Demo Store","storedimension_x":9,"storedimension_y":12},
              "zones":[{"zone_id":11,"store_id":1,"name":"Dairy & Breakfast","start_point_id":3,"x":4.5,"y":10.8}],
              "beacons":[{"beacon_id":16,"store_id":1,"uuid":"f00dc0de-5a11-4e7b-9c3a-6f6f64436f6d","major":1,"minor":1,"zone_id":11}],
              "navigation_points":[
                {"point_id":3,"store_id":1,"point_type":"beacon","x":4.5,"y":10.8},
                {"point_id":11,"store_id":1,"point_type":"shelf","x":1.8,"y":9.8},
                {"point_id":24,"store_id":1,"point_type":"entrance","x":4.5,"y":11.7},
                {"point_id":25,"store_id":1,"point_type":"exit","x":4.5,"y":0.3}
              ],
              "navigation_connections":[],
              "products":[{"product_id":11,"store_id":1,"name":"Apples","category":null,"price":1.99,"pickup_point_id":11}]
            }
        """.trimIndent()
        val store = StoreJson.decodeFromString(RemoteStoreDto.serializer(), json).toDomain()
        assertEquals("Apples", store.productsById.getValue(11).name)
        assertEquals(11, store.productsById.getValue(11).shelfPointId)
        assertEquals(3, store.beacons.single().pointId)
        assertEquals("11", store.beacons.single().zoneId)
        assertEquals(24, store.entrancePointId)
        assertEquals(25, store.checkoutPointId)
        assertTrue(store.connections.isEmpty())
        assertTrue(StoreDataValidator.validate(store, checkNavigation = false).isEmpty())
        assertFalse(StoreDataValidator.navigationIssues(store).isEmpty())
        assertFalse(store.zones.single().contains(4.5f, 10.8f))
    }
}
