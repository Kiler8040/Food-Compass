package nl.fontys.foodcompass.data.source

import kotlinx.serialization.json.Json
import nl.fontys.foodcompass.data.model.Store

/** Where store data comes from. Swap the implementation to talk to the real store server. */
interface StoreDataSource {
    suspend fun loadStore(): Store

    /** Same as [loadStore], plus a note when the data does not come live from the server. */
    suspend fun loadStoreWithSource(): StoreLoad = StoreLoad(loadStore())
}

/** A loaded store; [offlineNote] says which saved copy was used when the server was not reachable. */
data class StoreLoad(val store: Store, val offlineNote: String? = null)

val StoreJson = Json { ignoreUnknownKeys = true }
