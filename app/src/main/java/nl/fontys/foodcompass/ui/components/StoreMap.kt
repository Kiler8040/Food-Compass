package nl.fontys.foodcompass.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import android.graphics.BitmapFactory
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Side
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.navigation.RouteStop
import nl.fontys.foodcompass.ui.theme.DealOrange
import nl.fontys.foodcompass.ui.theme.FcAmber
import nl.fontys.foodcompass.ui.theme.PositionBlue

/**
 * Draws the store from its data (zones, shelving, route, stops, position). As in the design
 * document, the floor-plan image (store.imagePath) is display-only background; everything else
 * is placed with the stored x/y metres. Without an image the layout is drawn from the data.
 */
@Composable
fun StoreMap(
    store: Store,
    stops: List<RouteStop>,
    position: MapPoint?,
    positionConfident: Boolean,
    highlightedZoneId: String?,
    deals: List<Deal>,
    modifier: Modifier = Modifier,
    onZoneTap: ((String) -> Unit)? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val floorPlan: ImageBitmap? = remember(store.imagePath) {
        store.imagePath?.let { path ->
            runCatching { context.assets.open(path).use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }
    }
    // Layout drawn from the server's points while the server sends no shapes of its own.
    val demoBackdrop = remember(store) { demoBackdropFor(store) }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.6f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "pulse",
    )

    Column(modifier = modifier) {
        if (demoBackdrop != null) {
            Text(
                "Illustrative layout · server coordinates",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(store.width / store.height)
            .semantics { contentDescription = "Store map with your route" }
            .pointerInput(store, onZoneTap) {
                if (onZoneTap != null) {
                    detectTapGestures { tap ->
                        val scale = size.width / store.width
                        val x = tap.x / scale
                        val y = tap.y / scale
                        (demoBackdrop?.bands?.firstOrNull { it.contains(x, y) } ?: store.zoneNearest(x, y))
                            ?.let { onZoneTap(it.id) }
                    }
                }
            },
    ) {
        val scale = size.width / store.width
        // Markers keep a readable size on small stores, where one metre is many pixels.
        val mk = minOf(scale, 11.dp.toPx())
        fun p(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun p(point: MapPoint) = p(point.x, point.y)

        // Floor (+ optional floor-plan image, display only)
        drawRoundRect(colors.surfaceVariant, size = size, cornerRadius = CornerRadius(12f, 12f))
        floorPlan?.let {
            drawImage(it, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        }

        // Bands are inferred from the zone anchors, not measured BLE coverage.
        demoBackdrop?.bands?.forEach { band ->
            drawRect(
                color = Color(band.color).copy(alpha = 0.12f),
                topLeft = p(band.x, band.y),
                size = Size(band.width * scale, band.height * scale),
            )
        }

        // Zones (also on top of a floor-plan image, so customers can tap their zone)
        store.zones.forEach { zone ->
            val highlighted = zone.id == highlightedZoneId
            drawRect(
                color = Color(zone.color).copy(alpha = if (highlighted) 0.30f else 0.12f),
                topLeft = p(zone.x, zone.y),
                size = Size(zone.width * scale, zone.height * scale),
            )
            if (highlighted) {
                drawRect(
                    color = Color(zone.color),
                    topLeft = p(zone.x, zone.y),
                    size = Size(zone.width * scale, zone.height * scale),
                    style = Stroke(width = 2.5f),
                )
            }
        }

        // Shelf sections (display only): zone colour, section code, thick edge on the side you pick from
        (demoBackdrop?.shelves ?: store.shelfUnits).forEach { r ->
            val zoneColor = (demoBackdrop?.bands?.firstOrNull {
                it.contains(r.x + r.width / 2, r.y + r.height / 2)
            } ?: store.zoneAt(r.x + r.width / 2, r.y + r.height / 2))?.let { Color(it.color) }
            val topLeft = p(r.x, r.y)
            val w = r.width * scale
            val h = r.height * scale
            drawRoundRect(
                color = zoneColor?.copy(alpha = 0.75f) ?: colors.outline.copy(alpha = 0.55f),
                topLeft = topLeft,
                size = Size(w, h),
                cornerRadius = CornerRadius(4f, 4f),
            )
            if (r.label != null || r.front != null) {
                // thin separators between neighbouring sections
                drawRect(Color.White.copy(alpha = 0.6f), topLeft, Size(w, h), style = Stroke(width = 1.dp.toPx()))
            }
            r.front?.let { side ->
                val edge = 3.dp.toPx()
                val (start, end) = when (side) {
                    Side.N -> topLeft to Offset(topLeft.x + w, topLeft.y)
                    Side.S -> Offset(topLeft.x, topLeft.y + h) to Offset(topLeft.x + w, topLeft.y + h)
                    Side.W -> topLeft to Offset(topLeft.x, topLeft.y + h)
                    Side.E -> Offset(topLeft.x + w, topLeft.y) to Offset(topLeft.x + w, topLeft.y + h)
                }
                drawLine(
                    (zoneColor ?: colors.outline).copy(alpha = 1f).darken(),
                    start, end, strokeWidth = edge, cap = StrokeCap.Butt,
                )
            }
            r.label?.let {
                drawLabel(
                    textMeasurer, it, Offset(topLeft.x + w / 2, topLeft.y + h / 2), Color.White,
                    fontSize = (h * 0.45f / density).coerceIn(7f, 11f), bold = true, maxWidthPx = w,
                )
            }
        }

        // Walls (outer walls with the entrance / exit openings, partitions)
        // Another store without shelf shapes: every pickup point is drawn as a small square.
        if (demoBackdrop == null && store.shelfUnits.isEmpty()) {
            store.points.filter { it.type == PointType.SHELF }.forEach { point ->
                val color = point.zoneId?.let(store.zonesById::get)?.let { Color(it.color) } ?: colors.outline
                drawRoundRect(
                    color = color.copy(alpha = 0.75f),
                    topLeft = p(point) - Offset(mk * 0.55f, mk * 0.55f),
                    size = Size(mk * 1.1f, mk * 1.1f),
                    cornerRadius = CornerRadius(3f, 3f),
                )
            }
        }

        (demoBackdrop?.walls ?: store.walls).forEach { wall ->
            drawLine(
                colors.onSurfaceVariant, p(wall.x1, wall.y1), p(wall.x2, wall.y2),
                strokeWidth = 3.dp.toPx(), cap = StrokeCap.Square,
            )
        }

        // Zone names: at the position from the store data, or along the top of the zone
        (demoBackdrop?.bands ?: store.zones).forEach { zone ->
            val lx = zone.labelX
            val ly = zone.labelY
            val center = when {
                // Only an anchor (the beacon) from the server: name beside it, not on top of it
                zone.width <= 0f -> p((lx ?: zone.x) + 1.6f, ly ?: zone.y)
                lx != null && ly != null -> p(lx, ly)
                else -> p(zone.x + zone.width / 2, zone.y + 0.9f)
            }
            val room = if (lx != null) 2 * minOf(lx - zone.x, zone.x + zone.width - lx) else zone.width
            drawLabel(
                textMeasurer, zone.name.substringBefore(" &").substringBefore(","),
                center = center,
                color = if (demoBackdrop != null) colors.onSurface else Color(zone.color).copy(alpha = 1f),
                fontSize = (scale * 0.75f).coerceIn(8f, 12f),
                bold = true,
                maxWidthPx = if (demoBackdrop != null) null else (room * scale).takeIf { it > 0f },
            )
        }

        // Entrance / checkout: label beside the point, on the side with more room
        fun besidePoint(point: MapPoint): Offset {
            val dx = if (point.x + 1.5f <= store.width - 0.3f) 1.5f else -1.5f
            return p(point.x + dx, point.y)
        }
        store.pointsById[store.entrancePointId]?.let {
            drawLabel(textMeasurer, "IN ↑", besidePoint(it), colors.primary, fontSize = 11f, bold = true)
        }
        store.pointsById[store.checkoutPointId]?.let {
            drawLabel(textMeasurer, "EXIT", besidePoint(it), colors.onSurfaceVariant, fontSize = 9f, bold = true)
        }

        // Beacons (fixed radio points)
        store.points.filter { it.type == PointType.BEACON }.forEach { beacon ->
            drawCircle(PositionBlue.copy(alpha = 0.18f), radius = mk * 0.6f, center = p(beacon))
            drawCircle(colors.outline, radius = mk * 0.32f, center = p(beacon), style = Stroke(width = 2f))
            drawCircle(colors.outline, radius = mk * 0.12f, center = p(beacon))
        }

        // Route: next leg bold, later legs lighter
        stops.forEachIndexed { index, stop ->
            if (stop.pathFromPrevious.size < 2) return@forEachIndexed
            val path = Path().apply {
                moveTo(p(stop.pathFromPrevious.first()).x, p(stop.pathFromPrevious.first()).y)
                stop.pathFromPrevious.drop(1).forEach { lineTo(p(it).x, p(it).y) }
            }
            drawPath(
                path = path,
                color = if (index == 0) colors.primary else colors.primary.copy(alpha = 0.35f),
                style = Stroke(
                    width = if (index == 0) mk * 0.45f else mk * 0.28f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = if (index == 0) null else PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                ),
            )
        }

        // Deals on the route
        deals.forEach { deal ->
            store.pointsById[deal.product.shelfPointId]?.let { shelf ->
                val c = p(shelf.x, shelf.y) + Offset(mk * 0.9f, -mk * 0.9f)
                drawCircle(DealOrange, radius = mk * 0.45f, center = c)
                drawLabel(textMeasurer, "%", c, Color.White, fontSize = 9f, bold = true)
            }
        }

        // Stops: numbered, the next one emphasised
        stops.forEachIndexed { index, stop ->
            val c = p(stop.point)
            val isNext = index == 0
            val radius = mk * if (isNext) 0.85f else 0.65f
            if (isNext) drawCircle(FcAmber, radius = radius * 1.35f, center = c)
            drawCircle(if (stop.isCheckout) colors.secondary else colors.primary, radius = radius, center = c)
            drawLabel(
                textMeasurer,
                if (stop.isCheckout) "€" else "${index + 1}",
                c,
                Color.White,
                fontSize = (radius * 1.1f / density).coerceIn(7f, 14f),
                bold = true,
            )
        }

        // Customer position
        position?.let {
            val c = p(it)
            val base = mk * 0.6f
            drawCircle(
                PositionBlue.copy(alpha = if (positionConfident) 0.25f else 0.12f),
                radius = base * (if (positionConfident) 1.8f else 3.2f) * pulse,
                center = c,
            )
            drawCircle(Color.White, radius = base * 1.25f, center = c)
            drawCircle(if (positionConfident) PositionBlue else Color.Gray, radius = base, center = c)
        }
    }
    }
}

private fun DrawScope.drawLabel(
    measurer: TextMeasurer,
    text: String,
    center: Offset,
    color: Color,
    fontSize: Float,
    bold: Boolean = false,
    maxWidthPx: Float? = null,
) {
    val style = TextStyle(
        color = color,
        fontSize = fontSize.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
    )
    val layout = measurer.measure(text, style, maxLines = 1)
    if (maxWidthPx != null && layout.size.width > maxWidthPx) return
    // Keep the whole label inside the map (long zone names near the right wall).
    val margin = 4f
    val left = (center.x - layout.size.width / 2f)
        .coerceAtMost(size.width - layout.size.width - margin).coerceAtLeast(margin)
    drawText(layout, topLeft = Offset(left, center.y - layout.size.height / 2f))
}

private fun Color.darken(factor: Float = 0.65f) = Color(red * factor, green * factor, blue * factor, alpha)
