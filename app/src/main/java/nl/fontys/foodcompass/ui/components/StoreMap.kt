package nl.fontys.foodcompass.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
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
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.6f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "pulse",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(store.width / store.height)
            .semantics { contentDescription = "Store map with your route" }
            .pointerInput(store, onZoneTap) {
                if (onZoneTap != null) {
                    detectTapGestures { tap ->
                        val scale = size.width / store.width
                        store.zoneAt(tap.x / scale, tap.y / scale)?.let { onZoneTap(it.id) }
                    }
                }
            },
    ) {
        val scale = size.width / store.width
        fun p(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun p(point: MapPoint) = p(point.x, point.y)

        // Floor (+ optional floor-plan image, display only)
        drawRoundRect(colors.surfaceVariant, size = size, cornerRadius = CornerRadius(12f, 12f))
        floorPlan?.let {
            drawImage(it, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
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

        // Shelving units (display only)
        store.shelfUnits.forEach { r ->
            drawRoundRect(
                color = colors.outline.copy(alpha = 0.55f),
                topLeft = p(r.x, r.y),
                size = Size(r.width * scale, r.height * scale),
                cornerRadius = CornerRadius(4f, 4f),
            )
        }

        // Zone names along the back wall
        store.zones.forEach { zone ->
            drawLabel(
                textMeasurer, zone.name.substringBefore(" &").substringBefore(","),
                center = p(zone.x + zone.width / 2, 0.9f),
                color = Color(zone.color).copy(alpha = 1f),
                fontSize = (scale * 0.75f).coerceIn(8f, 13f),
                maxWidthPx = zone.width * scale,
            )
        }

        // Entrance / checkout
        store.pointsById[store.entrancePointId]?.let {
            drawLabel(textMeasurer, "IN ↑", p(it.x + 2.2f, it.y), colors.primary, fontSize = 11f, bold = true)
        }
        store.pointsById[store.checkoutPointId]?.let {
            drawLabel(textMeasurer, "CHECKOUT", p(it.x - 3.4f, it.y + 0.3f), colors.onSurfaceVariant, fontSize = 9f, bold = true)
        }

        // Beacons (fixed radio points)
        store.points.filter { it.type == PointType.BEACON }.forEach { beacon ->
            drawCircle(colors.outline, radius = scale * 0.32f, center = p(beacon), style = Stroke(width = 2f))
            drawCircle(colors.outline, radius = scale * 0.12f, center = p(beacon))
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
                    width = if (index == 0) scale * 0.45f else scale * 0.28f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = if (index == 0) null else PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                ),
            )
        }

        // Deals on the route
        deals.forEach { deal ->
            store.pointsById[deal.product.shelfPointId]?.let { shelf ->
                val c = p(shelf.x + 0.9f, shelf.y - 0.9f)
                drawCircle(DealOrange, radius = scale * 0.45f, center = c)
                drawLabel(textMeasurer, "%", c, Color.White, fontSize = (scale * 0.55f).coerceIn(7f, 12f), bold = true)
            }
        }

        // Stops: numbered, the next one emphasised
        stops.forEachIndexed { index, stop ->
            val c = p(stop.point)
            val isNext = index == 0
            val radius = scale * if (isNext) 0.85f else 0.65f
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
            val base = scale * 0.6f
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
    drawText(layout, topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f))
}
