package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.source.StoreFileDto
import nl.fontys.foodcompass.data.source.StoreJson
import nl.fontys.foodcompass.data.source.toDomain
import java.io.File
import java.time.LocalDate

/** Loads the same demo store that the app ships with (Gradle runs unit tests from the module dir). */
object TestData {
    val today: LocalDate = LocalDate.of(2026, 11, 10)

    val store: Store by lazy {
        val text = File("src/main/assets/demo_store.json").readText()
        StoreJson.decodeFromString(StoreFileDto.serializer(), text).toDomain(today)
    }

    fun productId(name: String): Int = store.products.first { it.name == name }.id
    fun shelf(name: String): Int = store.points.first { it.name == "Shelf $name" }.id
}
