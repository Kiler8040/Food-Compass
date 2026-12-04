package nl.fontys.foodcompass.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.UNCATEGORIZED
import nl.fontys.foodcompass.ui.components.categoryEmoji
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.domain.navigation.ShoppingPace
import nl.fontys.foodcompass.domain.navigation.ShoppingRoutePlanner
import nl.fontys.foodcompass.domain.validation.StoreDataValidator

data class ListRow(
    val item: ShoppingItem,
    val product: Product,
    val zone: Zone?,
    val shelfName: String?,
    val deal: Deal?,
)

data class CategoryChip(val name: String, val icon: String)

data class ShoppingListUiState(
    val storeName: String = "",
    val rows: List<ListRow> = emptyList(),
    val suggestions: List<Product> = emptyList(),
    /** Deals for products that are not on the list yet (home screen row). */
    val deals: List<Deal> = emptyList(),
    /** Every deal, for the Deals tab (products on the list are marked there). */
    val allDeals: List<Deal> = emptyList(),
    /** Shown in the header when the store comes from a saved copy instead of the server. */
    val offlineNote: String? = null,
    val inList: Set<Int> = emptySet(),
    /** Categories with at least one product, most products first. */
    val categories: List<CategoryChip> = emptyList(),
    val routeMetres: Float? = null,
    val estimatedSeconds: Int? = null,
    /** The estimate uses this customer's measured pace instead of typical values. */
    val paceLearned: Boolean = false,
    val totalPrice: Double = 0.0,
    val navigationAvailable: Boolean = false,
)

class ShoppingListViewModel(container: AppContainer, private val store: Store) : ViewModel() {

    private val repository = container.shoppingListRepository
    private val paceRepository = container.paceRepository
    private val recommender = NearExpiryRecommender(store)
    private val navigationAvailable = StoreDataValidator.navigationIssues(store).isEmpty()
    private val planner = if (navigationAvailable) ShoppingRoutePlanner(store, recommender) { paceRepository.pace.value } else null

    /** Categories with their picture (chosen by the app from the category name). */
    private val categories: List<CategoryChip> = store.products
        .filter { it.category.isNotBlank() && it.category != UNCATEGORIZED }
        .groupBy { it.category }
        .entries
        .sortedByDescending { it.value.size }
        .map { (name, _) -> CategoryChip(name, categoryEmoji(name)) }

    // Recalculated when the list changes or a new pace was learned during shopping.
    val state: StateFlow<ShoppingListUiState> = combine(repository.items, paceRepository.pace) { items, pace -> buildState(items, pace) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShoppingListUiState(storeName = store.name))

    private fun buildState(items: List<ShoppingItem>, pace: ShoppingPace): ShoppingListUiState {
        val rows = items.mapNotNull { item ->
            val product = store.productsById[item.productId] ?: return@mapNotNull null
            ListRow(item, product, store.zoneOf(product), store.shelfOf(product)?.name, recommender.dealFor(product.id))
        }
        val inList = items.map { it.productId }.toSet()
        val suggestions = rows
            .flatMap { it.product.pairsWith }
            .distinct()
            .filterNot { it in inList }
            .mapNotNull(store.productsById::get)
            .take(6)
        val plan = if (rows.isEmpty()) null else planner?.plan(store.entrancePointId, items)
        val total = rows.sumOf { row -> (row.deal?.discountedPrice ?: row.product.price) * row.item.quantity }

        return ShoppingListUiState(
            storeName = store.name,
            rows = rows,
            suggestions = suggestions,
            deals = recommender.allDeals().filterNot { it.product.id in inList },
            allDeals = recommender.allDeals(),
            offlineNote = store.offlineNote,
            inList = inList,
            categories = categories,
            routeMetres = plan?.totalMetres,
            estimatedSeconds = plan?.estimatedSeconds,
            paceLearned = pace.samples > 0,
            totalPrice = total,
            navigationAvailable = navigationAvailable,
        )
    }

    fun add(productId: Int) = repository.add(productId)
    fun increase(row: ListRow) = repository.setQuantity(row.product.id, row.item.quantity + 1)
    fun decrease(row: ListRow) = repository.setQuantity(row.product.id, row.item.quantity - 1)
    fun remove(productId: Int) = repository.remove(productId)
    fun clear() = repository.clear()
}
