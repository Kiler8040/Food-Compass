package nl.fontys.foodcompass.ui.components

import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Rect
import nl.fontys.foodcompass.data.model.Side
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Wall
import nl.fontys.foodcompass.data.model.Zone
import kotlin.math.abs

/**
 * Map layout of the demo store drawn from the server's own points: zone bands between the beacon
 * anchors, a shelf section next to every pickup point and walls with the entrance/exit openings.
 * Used only while the server sends no shapes of its own (shelf_units, walls, zone areas); as soon
 * as it does, those are drawn instead. Cosmetic only; never used by the route planner, positioning
 * or product lookups.
 */
internal data class DemoMapBackdrop(
    val bands: List<Zone>,
    val shelves: List<Rect>,
    val walls: List<Wall>,
)

private fun near(a: Float, b: Float) = abs(a - b) < 0.01f

internal fun supportsDemoBackdrop(store: Store): Boolean {
    if (store.id != 1 || store.name != "Demo Store" ||
        store.width != 9f || store.height != 12f ||
        store.imagePath != null || store.shelfUnits.isNotEmpty() || store.walls.isNotEmpty()
    ) return false
    val entrance = store.pointsById[store.entrancePointId] ?: return false
    val exit = store.pointsById[store.checkoutPointId] ?: return false
    if (!near(entrance.x, 4.5f) || !near(entrance.y, 11.7f) ||
        !near(exit.x, 4.5f) || !near(exit.y, 0.3f)) return false
    val shelves = store.points.filter { it.type == PointType.SHELF }
    // Four or five shelf rows (the fifth row, in the Drinks & Frozen zone, now comes from the server).
    val rowsY = if (shelves.any { near(it.y, 1.8f) }) listOf(1.8f, 3.8f, 5.8f, 7.8f, 9.8f) else listOf(3.8f, 5.8f, 7.8f, 9.8f)
    val expected = listOf(1.8f, 3.3f, 4.8f, 6.3f).flatMap { x -> rowsY.map { y -> x to y } }
    return shelves.size == expected.size && expected.all { (x, y) ->
        shelves.any { near(it.x, x) && near(it.y, y) }
    }
}

internal fun demoBackdropFor(store: Store): DemoMapBackdrop? {
    if (!supportsDemoBackdrop(store)) return null

    // Only the anchors are authoritative. Midpoint bands are a visual approximation.
    val anchors = store.zones.sortedBy { it.y }
    if (anchors.size != 5 || anchors.any { !it.y.isFinite() || it.y !in 0f..store.height } ||
        anchors.zipWithNext().any { (a, b) -> a.y >= b.y }) return null
    val palette = listOf(0xFF546E7AL, 0xFF1E88E5L, 0xFF8D6E63L, 0xFFFFB300L, 0xFF43A047L)
    val bands = anchors.mapIndexed { i, zone ->
        val top = if (i == 0) 0f else (anchors[i - 1].y + zone.y) / 2f
        val bottom = if (i == anchors.lastIndex) store.height else (zone.y + anchors[i + 1].y) / 2f
        zone.copy(
            color = palette[i], x = 0f, y = top, width = store.width,
            height = bottom - top, labelX = store.width - 1.05f, labelY = zone.y,
        )
    }

    // Draw each section next to its server pickup point, on the increasing-y side.
    // This keeps the pickup row free for horizontal walking. Leave the centre path open,
    // including the narrow gap between the centre beacon x=4.5 and pickup x=4.8.
    val centre = store.pointsById.getValue(store.entrancePointId).x
    val leftEdge = centre - 0.5f
    val rightEdge = centre + 0.5f
    val shelves = store.points.filter { it.type == PointType.SHELF }.map { point ->
        val left = if (point.x < centre) point.x - 0.6f else maxOf(point.x - 0.6f, rightEdge)
        val right = if (point.x < centre) minOf(point.x + 0.6f, leftEdge) else point.x + 0.6f
        Rect(
            x = left, y = point.y + 0.2f, width = right - left,
            height = 0.45f, label = point.id.toString(), front = Side.N,
        )
    }
    val walls = listOf(
        Wall(0f, 0f, leftEdge, 0f), Wall(rightEdge, 0f, store.width, 0f),
        Wall(0f, store.height, leftEdge, store.height),
        Wall(rightEdge, store.height, store.width, store.height),
        Wall(0f, 0f, 0f, store.height), Wall(store.width, 0f, store.width, store.height),
    )
    return DemoMapBackdrop(bands, shelves, walls)
}
