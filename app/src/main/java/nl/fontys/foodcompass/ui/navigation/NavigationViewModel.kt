package nl.fontys.foodcompass.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.domain.deals.Alternative
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.domain.navigation.PositionSnapper
import nl.fontys.foodcompass.domain.navigation.RoutePlan
import nl.fontys.foodcompass.domain.navigation.RouteStop
import nl.fontys.foodcompass.domain.navigation.ShoppingRoutePlanner
import nl.fontys.foodcompass.positioning.BleBeaconScanner
import nl.fontys.foodcompass.positioning.PositioningEngine
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.positioning.SimulatedBeaconScanner
import nl.fontys.foodcompass.positioning.ZoneEstimate

enum class PositionSource {
    ENTRANCE,
    /** Beacon point was close to the route → dot snapped onto the route. */
    SNAPPED_TO_ROUTE,
    /** Beacon point was off the route → dot on the beacon point, route recalculated. */
    BEACON_POINT,
    /** Customer confirmed a shelf ("Picked"/"Skip"). */
    STOP,
}

data class HandledItem(val product: Product, val item: ShoppingItem, val price: Double)

data class NavigationUiState(
    val store: Store,
    val plan: RoutePlan? = null,
    val position: MapPoint? = null,
    val positionSource: PositionSource = PositionSource.ENTRANCE,
    val positionConfident: Boolean = false,
    val positioning: ZoneEstimate = ZoneEstimate(PositioningStatus.NO_SIGNAL, null),
    val positioningZone: Zone? = null,
    val collected: List<HandledItem> = emptyList(),
    val skipped: List<HandledItem> = emptyList(),
    val totalItems: Int = 0,
    val simulate: Boolean = false,
    /** Walked distance so far (sum of completed legs), for the completion summary. */
    val walkedMetres: Float = 0f,
    val checkoutConfirmed: Boolean = false,
) {
    val handledCount: Int get() = collected.size + skipped.size

    /** Every product is picked or skipped; checkout is still a separate final stop. */
    val allHandled: Boolean get() = totalItems > 0 && handledCount >= totalItems
    val shoppingCompleted: Boolean get() = allHandled && checkoutConfirmed

    // Wait for the route to be recalculated from the current position with no product stops.
    val checkoutLegReady: Boolean get() = allHandled && plan != null &&
        plan.start.id == position?.id && plan.stops.none { !it.isCheckout }

    val nextStop: RouteStop?
        get() = if (shoppingCompleted) null
        else if (allHandled) {
            if (checkoutLegReady) plan?.stops?.singleOrNull { it.isCheckout } else null
        } else plan?.stops?.firstOrNull { !it.isCheckout }
}

/**
 * Drives the in-store navigation (design: "Navigate and collect products" loop):
 * keeps the customer's position (beacons + snapping rule, manual zone pick, or last shelf),
 * re-plans the remaining route when the position or list changes, and tracks which products
 * were picked or skipped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NavigationViewModel(container: AppContainer, private val store: Store) : ViewModel() {

    private val repository = container.shoppingListRepository
    private val recommender = NearExpiryRecommender(store)
    private val planner = ShoppingRoutePlanner(store, recommender)
    private val engine = PositioningEngine(
        store = store,
        realScanner = BleBeaconScanner(container.appContext, store.beacons.firstOrNull()?.uuid ?: ""),
        simulatedScanner = SimulatedBeaconScanner(store),
        reporter = container.zoneReporter,
        scope = viewModelScope,
    )

    private val picked = MutableStateFlow<Set<Int>>(emptySet())
    private val skipped = MutableStateFlow<Set<Int>>(emptySet())
    private val position = MutableStateFlow(store.entrancePointId to PositionSource.ENTRANCE)
    private val simulate = MutableStateFlow(false)
    private val walked = MutableStateFlow(0f)
    private val checkoutConfirmed = MutableStateFlow(false)

    private val handled = combine(picked, skipped) { p, s -> p + s }

    private val plan = combine(repository.items, handled, position) { items, handledIds, (pointId, _) ->
        Triple(items, handledIds, pointId)
    }.mapLatest { (items, handledIds, pointId) ->
        planner.plan(pointId, items.filterNot { it.productId in handledIds }, alreadyInTrolley = handledIds)
    }.flowOn(Dispatchers.Default)

    private val lists = combine(repository.items, picked, skipped) { items, p, s ->
        Triple(items.size, handledItems(items, p), handledItems(items, s))
    }

    val state: StateFlow<NavigationUiState> = combine(
        plan,
        lists,
        position,
        combine(engine.state, simulate, ::Pair),
        combine(walked, checkoutConfirmed, ::Pair),
    ) { plan, (total, collected, skippedItems), (pointId, source), (estimate, simulating), (walkedMetres, confirmed) ->
        NavigationUiState(
            store = store,
            plan = plan,
            position = store.pointsById[pointId],
            positionSource = source,
            positionConfident = source == PositionSource.STOP ||
                estimate.status == PositioningStatus.CONFIRMED || estimate.status == PositioningStatus.MANUAL,
            positioning = estimate,
            positioningZone = estimate.zoneId?.let(store.zonesById::get),
            collected = collected,
            skipped = skippedItems,
            totalItems = total,
            simulate = simulating,
            walkedMetres = walkedMetres,
            checkoutConfirmed = confirmed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NavigationUiState(store))

    init {
        viewModelScope.launch { engine.state.collect(::onZoneEstimate) }
    }

    // --- Lifecycle: scan only while the screen is visible (battery + Android scan limits) ---------

    fun onScreenVisible() = engine.start(simulate.value)
    fun onScreenHidden() = engine.stop()
    fun refreshPositioning() = engine.start(simulate.value)

    fun setSimulation(enabled: Boolean) {
        simulate.value = enabled
        if (enabled) store.pointsById[position.value.first]?.let { engine.setSimulatedPosition(it.x, it.y) }
        engine.start(enabled)
    }

    // --- Customer actions ----------------------------------------------------------------------

    /** Customer tapped a zone on the map because the signal is unclear (status Manual). */
    fun pickZone(zoneId: String) {
        engine.pickZoneManually(zoneId)
        if (simulate.value) {
            store.beaconPointFor(zoneId)?.let(store.pointsById::get)?.let { engine.setSimulatedPosition(it.x, it.y) }
        }
    }

    fun pick(productId: Int) = handle(productId, picked)
    fun skip(productId: Int) = handle(productId, skipped)

    /** Undo a picked or skipped product: it goes back into the route. */
    fun restore(productId: Int) {
        checkoutConfirmed.value = false
        picked.update { it - productId }
        skipped.update { it - productId }
    }

    /** "Substitute": swap the product for a discounted near-expiry alternative. */
    fun substitute(alternative: Alternative) = repository.replace(alternative.original.id, alternative.deal.product.id)

    fun addDeal(deal: Deal) {
        checkoutConfirmed.value = false
        repository.add(deal.product.id)
    }

    /** Arrival is explicitly confirmed; a nearby beacon alone cannot prove checkout arrival. */
    fun confirmCheckout() {
        if (checkoutConfirmed.value) return
        val currentItems = repository.items.value
        val handledIds = picked.value + skipped.value
        if (currentItems.isEmpty() || currentItems.any { it.productId !in handledIds }) return
        val snapshot = state.value
        val stop = snapshot.nextStop?.takeIf { it.isCheckout } ?: return
        if (stop.point.id != store.checkoutPointId || snapshot.plan?.start?.id != position.value.first) return
        checkoutConfirmed.value = true
        walked.update { it + stop.distanceFromPrevious }
        moveTo(store.checkoutPointId, PositionSource.STOP)
    }

    /** Removes the collected products from the list; skipped ones stay for next time. */
    fun finishShopping() {
        if (!checkoutConfirmed.value) return
        val handledIds = picked.value + skipped.value
        if (repository.items.value.any { it.productId !in handledIds }) return
        picked.value.forEach(repository::remove)
        picked.value = emptySet()
        skipped.value = emptySet()
        checkoutConfirmed.value = false
    }

    private fun handle(productId: Int, target: MutableStateFlow<Set<Int>>) {
        if (checkoutConfirmed.value || productId in picked.value || productId in skipped.value) return
        val stop = state.value.plan?.stops?.firstOrNull { s -> s.items.any { it.product.id == productId } } ?: return
        target.update { it + productId }
        // When the last product of a shelf is handled, the customer is standing at that shelf.
        if (stop.items.all { it.product.id == productId || it.product.id in picked.value || it.product.id in skipped.value }) {
            moveTo(stop.point.id, PositionSource.STOP)
            walked.update { it + stop.distanceFromPrevious }
        }
    }

    private fun moveTo(pointId: Int, source: PositionSource) {
        position.value = pointId to source
        if (simulate.value) store.pointsById[pointId]?.let { engine.setSimulatedPosition(it.x, it.y) }
    }

    /** Design 3.3: snap to the route when the beacon is close to it, else to the beacon point. */
    private fun onZoneEstimate(estimate: ZoneEstimate) {
        if (checkoutConfirmed.value) return
        val zoneId = estimate.zoneId ?: return
        if (estimate.status != PositioningStatus.CONFIRMED && estimate.status != PositioningStatus.MANUAL) return
        if (store.pointsById[position.value.first]?.zoneId == zoneId) return // already in that zone
        val beaconPoint = store.beaconPointFor(zoneId) ?: return
        val routePath = state.value.plan?.stops.orEmpty().flatMap { stop -> stop.pathFromPrevious.map { it.id } }
        val snap = PositionSnapper.snap(store, beaconPoint, routePath)
        position.value = snap.pointId to
            if (snap.snappedToRoute) PositionSource.SNAPPED_TO_ROUTE else PositionSource.BEACON_POINT
    }

    private fun handledItems(items: List<ShoppingItem>, ids: Set<Int>): List<HandledItem> =
        items.filter { it.productId in ids }.mapNotNull { item ->
            store.productsById[item.productId]?.let { product ->
                val unit = recommender.dealFor(product.id)?.discountedPrice ?: product.price
                HandledItem(product, item, unit * item.quantity)
            }
        }

    override fun onCleared() {
        engine.stop()
    }
}
