package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.source.StoreFileDto
import nl.fontys.foodcompass.data.source.StoreJson
import nl.fontys.foodcompass.data.source.parseServerStore
import nl.fontys.foodcompass.data.source.toDomain
import nl.fontys.foodcompass.domain.navigation.ZoneMap
import java.io.File
import java.time.LocalDate

/** Test stores (Gradle runs unit tests from the module dir). The app itself holds no store data. */
object TestData {
    val today: LocalDate = LocalDate.of(2026, 11, 10)

    /** The old invented classroom store, kept only as a test fixture for the route and recipe logic. */
    val store: Store by lazy {
        val text = File("src/test/resources/demo/demo_store.json").readText()
        StoreJson.decodeFromString(StoreFileDto.serializer(), text).toDomain(today)
    }

    /** Response of GET /api/stores/1/data after server_store_data.sql and demo_stock_batches.sql (4 Dec 2026). */
    val serverJson: String by lazy { File("src/test/resources/server/store_1_data_full.json").readText() }

    /** [serverJson] as the app loads it. */
    val serverStore: Store by lazy { ZoneMap.assignZones(parseServerStore(serverJson, storeId = 1)) }

    fun productId(name: String): Int = store.products.first { it.name == name }.id
    fun shelf(name: String): Int = store.points.first { it.name == "Shelf $name" }.id
}
