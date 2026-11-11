package nl.fontys.foodcompass.data.source

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import nl.fontys.foodcompass.data.model.Store

/** Where store data comes from. Swap the implementation to talk to the real store server. */
interface StoreDataSource {
    suspend fun loadStore(): Store
}

val StoreJson = Json { ignoreUnknownKeys = true }

/**
 * Reads the demo store bundled in assets/demo_store.json (simulated supermarket).
 *
 * TODO(network & cloud): add a RemoteStoreDataSource that downloads the same JSON over HTTPS
 *  from the store server and caches it, so zone detection still works when the network drops.
 */
class AssetStoreDataSource(
    private val context: Context,
    private val fileName: String = "demo_store.json",
) : StoreDataSource {
    override suspend fun loadStore(): Store = withContext(Dispatchers.IO) {
        val text = context.assets.open(fileName).bufferedReader().use { it.readText() }
        StoreJson.decodeFromString(StoreFileDto.serializer(), text).toDomain()
    }
}
