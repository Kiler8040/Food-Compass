package nl.fontys.foodcompass.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.domain.recipe.ProductMatcher

data class SearchRow(
    val product: Product,
    val zone: Zone?,
    val shelfName: String?,
    val deal: Deal?,
    val quantityInList: Int,
    val recipeAmount: String? = null,
)

data class SearchUiState(
    val query: String = "",
    val zoneFilter: String? = null,
    val zones: List<Zone> = emptyList(),
    val results: List<SearchRow> = emptyList(),
)

class SearchViewModel(container: AppContainer, private val store: Store) : ViewModel() {
    private val repository = container.shoppingListRepository
    private val matcher = ProductMatcher(store.products)
    private val recommender = NearExpiryRecommender(store)
    private val productZones = store.products.mapNotNull { store.shelfOf(it)?.zoneId }.toSet()
    private val filterZones = store.zones.filter { it.id in productZones }

    private val query = MutableStateFlow("")
    private val zoneFilter = MutableStateFlow<String?>(null)

    val state: StateFlow<SearchUiState> = combine(query, zoneFilter, repository.items) { q, zone, items ->
        val itemsByProduct = items.associateBy { it.productId }
        val products = matcher.search(q)
            .filter { zone == null || store.shelfOf(it)?.zoneId == zone }
            .let { list -> if (q.isBlank()) list.sortedWith(compareBy({ store.shelfOf(it)?.name }, { it.name })) else list }
        SearchUiState(
            query = q,
            zoneFilter = zone,
            zones = filterZones,
            results = products.map {
                SearchRow(
                    it, store.zoneOf(it), store.shelfOf(it)?.name, recommender.dealFor(it.id),
                    itemsByProduct[it.id]?.quantity ?: 0,
                    itemsByProduct[it.id]?.recipeAmountLabel,
                )
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState(zones = filterZones))

    fun setQuery(value: String) { query.value = value }
    fun setZoneFilter(zoneId: String?) { zoneFilter.value = if (zoneFilter.value == zoneId) null else zoneId }
    fun add(productId: Int) = repository.add(productId)
    fun remove(productId: Int) = repository.remove(productId)
}
