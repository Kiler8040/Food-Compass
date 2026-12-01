package nl.fontys.foodcompass

import android.content.Context
import nl.fontys.foodcompass.data.repository.PaceRepository
import nl.fontys.foodcompass.data.repository.ShoppingListRepository
import nl.fontys.foodcompass.data.repository.StoreRepository
import nl.fontys.foodcompass.data.source.AssetStoreDataSource
import nl.fontys.foodcompass.data.source.RemoteStoreDataSource
import nl.fontys.foodcompass.data.source.AiApiClient
import nl.fontys.foodcompass.positioning.LogZoneReporter
import nl.fontys.foodcompass.positioning.ZoneReporter
import nl.fontys.foodcompass.data.auth.FirebaseAuthRepository

/**
 * Manual dependency injection: one place that creates the shared objects.
 * To connect the real store server later, only [storeRepository]'s data source changes here.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    // Enable only after the main backend serves the agreed StoreFileDto contract.
    val useServerStore = true
    private val storeId = 1
    val firebaseAuthRepository = FirebaseAuthRepository()
    val storeRepository = StoreRepository(
        if (useServerStore) RemoteStoreDataSource(
            storeId = storeId,
            authRepository = firebaseAuthRepository)
        else AssetStoreDataSource(appContext)
    )
    val aiApiClient = AiApiClient(
        authRepository = firebaseAuthRepository
    )
    val shoppingListRepository = ShoppingListRepository(
        appContext,
        storageName = if (useServerStore) "shopping_list_server_$storeId" else "shopping_list"
    )
    val zoneReporter: ZoneReporter = LogZoneReporter()
    /** Learned walking/picking speed for accurate time estimates. */
    val paceRepository = PaceRepository(appContext)

}
