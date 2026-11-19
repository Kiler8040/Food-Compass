package nl.fontys.foodcompass.ui.components

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Rect
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Wall
import nl.fontys.foodcompass.data.model.Zone
import kotlin.math.abs

/** Cosmetic backdrop only; never used by the route planner, positioning or product lookups. */
internal data class DemoMapBackdrop(
    val bands: List<Zone>,
    val shelves: List<Rect>,
    val walls: List<Wall>,
)

internal fun supportsDemoBackdrop(store: Store): Boolean {
    if (store.id != 1 || store.name != "Demo Store" ||
        store.width != 9f || store.height != 12f ||
        store.imagePath != null || store.shelfUnits.isNotEmpty() || store.walls.isNotEmpty()
    ) return false
    val entrance = store.pointsById[store.entrancePointId] ?: return false
    val exit = store.pointsById[store.checkoutPointId] ?: return false
    fun near(a: Float, b: Float) = abs(a - b) < 0.01f
    if (!near(entrance.x, 4.5f) || !near(entrance.y, 11.7f) ||
        !near(exit.x, 4.5f) || !near(exit.y, 0.3f)) return false
    // Restrict the fallback to the known current classroom demo layout.
    val shelves = store.points.filter { it.type == PointType.SHELF }
    val expected = listOf(1.8f, 3.3f, 4.8f, 6.3f).flatMap { x ->
        listOf(3.8f, 5.8f, 7.8f, 9.8f).map { y -> x to y }
    }
    return shelves.size == expected.size && expected.all { (x, y) ->
        shelves.any { near(it.x, x) && near(it.y, y) }
    }
}

internal fun demoBackdropFor(store: Store, original: Store): DemoMapBackdrop? {
    if (!supportsDemoBackdrop(store) || original.width != store.width ||
        original.height != store.height || original.shelfUnits.isEmpty()) return null

    // The old demo shelf rows spanned the new central path. Trim the inner sections
    // to leave a one-metre illustrative passage, and drop the obsolete shelf codes.
    val leftEdge = 4f
    val rightEdge = 5f
    val shelves = original.shelfUnits.flatMap { shelf ->
        val end = shelf.x + shelf.width
        listOf(shelf.x to minOf(end, leftEdge), maxOf(shelf.x, rightEdge) to end)
            .mapNotNull { (left, right) ->
                if (right - left > 0.05f) shelf.copy(x = left, width = right - left, label = null)
                else null
            }
    }
    // Keep the exterior outline, but use the new central door positions.
    // The old internal partition would block the new exit route, so omit it.
    val walls = listOf(
        Wall(0f, 0f, leftEdge, 0f), Wall(rightEdge, 0f, store.width, 0f),
        Wall(0f, store.height, leftEdge, store.height),
        Wall(rightEdge, store.height, store.width, store.height),
        Wall(0f, 0f, 0f, store.height), Wall(store.width, 0f, store.width, store.height),
    )
    return DemoMapBackdrop(original.zones, shelves, walls)
}
