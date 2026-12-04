package nl.fontys.foodcompass.data.repository

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.source.StoreDataSource
import nl.fontys.foodcompass.domain.navigation.ZoneMap
import nl.fontys.foodcompass.domain.validation.StoreDataValidator

sealed interface StoreState {
    data object Loading : StoreState
    data class Ready(val store: Store) : StoreState
    data class Failed(val message: String) : StoreState
}

/** Loads the store once and keeps it in memory for every screen. */
class StoreRepository(private val source: StoreDataSource) {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    val state: StateFlow<StoreState> = _state.asStateFlow()
    private val mutex = Mutex()

    suspend fun load(force: Boolean = false) = mutex.withLock {
        if (!force && _state.value is StoreState.Ready) return@withLock
        _state.value = StoreState.Loading
        _state.value = try {
            // All store data comes from the server. Only points the server sends without a zone get
            // the zone of the nearest beacon along the walkways (ZoneMap); nothing else is added.
            val loaded = source.loadStoreWithSource()
            val store = ZoneMap.assignZones(loaded.store)
            StoreDataValidator.validate(store).forEach { Log.w(TAG, "Data quality: $it") }
            StoreState.Ready(store.copy(offlineNote = loaded.offlineNote))
        } catch (e: Exception) {
            Log.e(TAG, "Could not load store", e)
            StoreState.Failed(e.message ?: "Unknown error")
        }
    }

    private companion object {
        const val TAG = "StoreRepository"
    }
}
