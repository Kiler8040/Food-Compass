package nl.fontys.foodcompass

import android.content.Context
import nl.fontys.foodcompass.data.repository.ShoppingListRepository
import nl.fontys.foodcompass.data.repository.StoreRepository
import nl.fontys.foodcompass.data.source.AssetStoreDataSource
import nl.fontys.foodcompass.positioning.LogZoneReporter
import nl.fontys.foodcompass.positioning.ZoneReporter

/**
 * Manual dependency injection: one place that creates the shared objects.
 * To connect the real store server later, only [storeRepository]'s data source changes here.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val storeRepository = StoreRepository(AssetStoreDataSource(appContext))
    val shoppingListRepository = ShoppingListRepository(appContext)
    val zoneReporter: ZoneReporter = LogZoneReporter()
}
