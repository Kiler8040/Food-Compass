package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.source.parseServerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OfflineCopyAndZoneTapTest {
    /** Response of the live server on 4 Dec 2026 (old /data: zone anchors only, no stock). */
    private val builtIn = File("src/test/resources/server/store_1_data_2026-12-04.json").readText()

    @Test
    fun `a saved server response is a valid store for store 1`() {
        val store = parseServerStore(builtIn, storeId = 1)
        assertEquals("Demo Store", store.name)
        assertEquals(5, store.zones.size)
        assertEquals(5, store.beacons.size)
        assertTrue(store.products.size >= 10)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a copy of another store is refused`() {
        parseServerStore(builtIn, storeId = 2)
    }

    @Test
    fun `tapping the map finds a server zone even though it has no size`() {
        val store = parseServerStore(builtIn, storeId = 1)
        assertTrue(store.zones.all { it.width == 0f && it.height == 0f })
        // No zone contains the tap, so the closest zone is used.
        assertEquals(null, store.zoneAt(2f, 3f))
        assertEquals("15", store.zoneNearest(2f, 3f)?.id)   // back of the store
        assertEquals("11", store.zoneNearest(8f, 10.5f)?.id) // near the entrance
        assertEquals("13", store.zoneNearest(1f, 6.9f)?.id)  // middle row
    }
}
