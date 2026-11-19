package nl.fontys.foodcompass.domain.validation

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.navigation.StoreGraph

/**
 * Data quality checks from the Analysis document: missing product locations, duplicate
 * identifiers, invalid dates/quantities – plus graph checks that would break navigation.
 * Returns human-readable issues; an empty list means the data is consistent.
 */
object StoreDataValidator {

    fun validate(store: Store, checkNavigation: Boolean = true): List<String> = buildList {
        duplicates(store.points.map { it.id }).forEach { add("Duplicate point id $it") }
        duplicates(store.products.map { it.id }).forEach { add("Duplicate product id $it") }
        duplicates(store.connections.map { it.id }).forEach { add("Duplicate connection id $it") }
        duplicates(store.batches.map { it.id }).forEach { add("Duplicate batch id $it") }
        duplicates(store.beacons.map { it.key }).forEach { add("Duplicate beacon $it") }
        duplicates(store.beacons.map { it.id }).forEach { add("Duplicate beacon id $it") }

        store.products.forEach { p ->
            val shelf = store.pointsById[p.shelfPointId]
            when {
                shelf == null -> add("Product ${p.id} '${p.name}' has no location (point ${p.shelfPointId} missing)")
                shelf.type != PointType.SHELF -> add("Product ${p.id} '${p.name}' is placed on a ${shelf.type}, not a shelf")
            }
            if (p.price < 0) add("Product ${p.id} has a negative price")
            p.pairsWith.filterNot(store.productsById::containsKey)
                .forEach { add("Product ${p.id} pairs with unknown product $it") }
            p.substitutes.filterNot(store.productsById::containsKey)
                .forEach { add("Product ${p.id} has unknown substitute $it") }
        }

        store.batches.forEach { b ->
            if (b.productId !in store.productsById) add("Batch ${b.id} belongs to unknown product ${b.productId}")
            if (b.quantity < 0) add("Batch ${b.id} has an invalid quantity ${b.quantity}")
            if (b.discountPercent !in 0..100) add("Batch ${b.id} has an invalid discount ${b.discountPercent}%")
        }

        store.connections.forEach { c ->
            if (c.from !in store.pointsById || c.to !in store.pointsById) add("Connection ${c.id} uses an unknown point")
            if (!c.distance.isFinite() || c.distance <= 0f) add("Connection ${c.id} has an invalid distance")
        }

        store.beacons.forEach { b ->
            if (b.zoneId !in store.zonesById) add("Beacon ${b.minor} points to unknown zone ${b.zoneId}")
            val point = store.pointsById[b.pointId]
            if (point == null) add("Beacon ${b.minor} is installed at unknown point ${b.pointId}")
            else if (point.type != PointType.BEACON) add("Beacon ${b.minor} is installed at a ${point.type} point, expected BEACON")
            if (b.major != store.beaconMajor) add("Beacon ${b.minor} has major ${b.major}, store expects ${store.beaconMajor}")
        }

        if (checkNavigation) addAll(navigationIssues(store))
    }

    /** Missing routes must not prevent shopping, but must prevent navigation. */
    fun navigationIssues(store: Store): List<String> = buildList {
        if (store.connections.isEmpty()) {
            add("No navigation connections supplied by the store")
            return@buildList
        }
        val graph = StoreGraph(store.connections)
        val reachable = graph.shortestPathsFrom(store.entrancePointId).distance.keys
        store.points.filter { it.type == PointType.SHELF || it.type == PointType.CHECKOUT || it.type == PointType.BEACON }
            .filterNot { it.id in reachable }
            .forEach { add("Point ${it.id} '${it.name}' cannot be reached from the entrance") }
    }

    private fun <T> duplicates(values: List<T>): Set<T> =
        values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
}
