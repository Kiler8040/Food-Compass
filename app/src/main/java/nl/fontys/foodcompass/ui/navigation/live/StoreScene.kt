package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.ui.graphics.Color
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.Side
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.ui.components.demoBackdropFor
import kotlin.math.hypot

/** A shelf section extruded into a box. Display only, like the 2D map's shelf rectangles. */
data class SceneShelf(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val height: Float,
    val color: Color,
    val label: String,
    /** Pickup point that belongs to this section, used for tapping a shelf to see its products. */
    val point: MapPoint?,
    val products: List<Product>,
    val front: Side?,
) {
    val centerX: Float get() = (x0 + x1) / 2f
    val centerY: Float get() = (y0 + y1) / 2f
}

data class SceneWall(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

data class SceneFloorPatch(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val color: Color)

/** Hanging aisle sign above a zone, like the category signs in a real supermarket. */
data class SceneSign(val x: Float, val y: Float, val text: String, val color: Color)

/** 3D-ready description of one store, built once from the same data as the 2D map. */
class StoreScene(val store: Store) {
    val width: Float = store.width
    val depth: Float = store.height

    // Layout drawn from the server's points while the server sends no shapes of its own.
    private val backdrop = demoBackdropFor(store)

    val floor: List<SceneFloorPatch> = (backdrop?.bands ?: store.zones.filter { it.width > 0f && it.height > 0f }).map { z ->
        SceneFloorPatch(z.x, z.y, z.x + z.width, z.y + z.height, Color(z.color))
    }

    val shelves: List<SceneShelf> = run {
        val shelfPoints = store.points.filter { it.type == PointType.SHELF }
        (backdrop?.shelves ?: store.shelfUnits).map { r ->
            val cx = r.x + r.width / 2f
            val cy = r.y + r.height / 2f
            val point = r.label?.toIntOrNull()?.let(store.pointsById::get)?.takeIf { it.type == PointType.SHELF }
                ?: store.points.firstOrNull { it.type == PointType.SHELF && it.name.endsWith(" ${r.label}") }
                ?: shelfPoints.minByOrNull { hypot(it.x - cx, it.y - cy) }?.takeIf { hypot(it.x - cx, it.y - cy) < 1.6f }
            val zone = (backdrop?.bands?.firstOrNull { it.contains(cx, cy) }) ?: store.zoneAt(cx, cy)
            SceneShelf(
                x0 = r.x, y0 = r.y, x1 = r.x + r.width, y1 = r.y + r.height,
                height = SHELF_HEIGHT,
                color = zone?.let { Color(it.color) } ?: Color(0xFF90A4AE),
                label = point?.let(::shortName) ?: r.label ?: "",
                point = point,
                products = point?.let { p -> store.products.filter { it.shelfPointId == p.id } }.orEmpty(),
                front = r.front,
            )
        }
    }

    val walls: List<SceneWall> = (backdrop?.walls ?: store.walls).map { SceneWall(it.x1, it.y1, it.x2, it.y2) }
        .ifEmpty {
            listOf(
                SceneWall(0f, 0f, width, 0f), SceneWall(width, 0f, width, depth),
                SceneWall(width, depth, 0f, depth), SceneWall(0f, depth, 0f, 0f),
            )
        }

    val signs: List<SceneSign> = (backdrop?.bands ?: store.zones).map { z ->
        // Above the zone's anchor (drawn layout), the label position from the store data, or the middle of the zone.
        val x = if (backdrop != null) store.width / 2f else (z.labelX ?: (z.x + z.width / 2f)).coerceIn(1f, store.width - 1f)
        val y = if (backdrop != null) (store.zones.firstOrNull { it.id == z.id }?.y ?: (z.y + z.height / 2f))
            else z.labelY ?: (z.y + z.height / 2f)
        SceneSign(x, y, z.name.substringBefore(" &").substringBefore(","), Color(z.color))
    }

    /** Nearest shelf box to a pickup point, to tell the customer on which side it is. */
    fun shelfFor(point: MapPoint): SceneShelf? =
        shelves.firstOrNull { it.point?.id == point.id }
            ?: shelves.minByOrNull { hypot(it.centerX - point.x, it.centerY - point.y) }
                ?.takeIf { hypot(it.centerX - point.x, it.centerY - point.y) < 1.6f }

    companion object {
        /** "Shelf S12" → "S12", "Pickup point 10" → "10": short enough for a label in 3D. */
        fun shortName(point: MapPoint): String {
            val name = point.name.removePrefix("Shelf ").trim()
            if (name.length in 1..4) return name
            return name.substringAfterLast(' ').takeIf { it.length in 1..4 } ?: point.id.toString()
        }

        /** Classroom demo shelves are low; real gondolas are ~1.8 m. Low keeps the route visible. */
        const val SHELF_HEIGHT = 1.35f
        const val WALL_HEIGHT = 2.4f
        const val EYE_HEIGHT = 1.6f
    }
}
