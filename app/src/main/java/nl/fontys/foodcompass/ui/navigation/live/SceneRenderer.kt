package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.Side
import nl.fontys.foodcompass.domain.navigation.Maneuver
import nl.fontys.foodcompass.domain.navigation.ManeuverType
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

val RouteBlue = Color(0xFF1A73E8)
val RouteBlueDark = Color(0xFF0B57D0)
val DestinationRed = Color(0xFFEA4335)
private val SkyTop = Color(0xFFD5DEE8)
private val SkyBottom = Color(0xFFF1F3F5)
private val Ground = Color(0xFFE2E6DE)
private val StoreFloor = Color(0xFFF8F8F4)
private val WallColor = Color(0xFFCAD2DA)

/** What the scene needs for one frame. */
class SceneFrame(
    val pose: CameraPose,
    val leg: RoutePolyline?,
    val progress: Float,
    val laterLegs: List<RoutePolyline>,
    val nextManeuver: Maneuver?,
    val destination: MapPoint?,
    val destinationLabel: String?,
    val destinationIsCheckout: Boolean,
    val laterStops: List<Pair<MapPoint, String>>,
    val targetShelf: SceneShelf?,
    val selectedShelf: SceneShelf?,
    val userX: Float,
    val userY: Float,
    val userHeading: Float,
    val showPuck: Boolean,
    val puckConfident: Boolean,
    val seconds: Float,
)

/** Screen area of a drawn shelf, for tapping it. */
class ShelfHit(val bounds: Rect, val depth: Float, val shelf: SceneShelf)

/**
 * Draws the store in perspective (painter's algorithm): sky and floor, the route as a ribbon
 * on the floor with moving chevrons, the next turn arrow, extruded shelves, hanging zone signs,
 * the destination pin and the customer's arrow.
 */
fun DrawScope.drawStoreScene(scene: StoreScene, frame: SceneFrame, text: TextMeasurer, hits: MutableList<ShelfHit>) {
    val pr = Projector(frame.pose, size.width, size.height)
    hits.clear()

    // --- Background -------------------------------------------------------------------------
    drawRect(Brush.verticalGradient(listOf(SkyTop, SkyBottom)))
    pr.floorRect(-40f, -40f, scene.width + 40f, scene.depth + 40f)?.let { drawPath(it, Ground) }
    pr.floorRect(0f, 0f, scene.width, scene.depth)?.let { drawPath(it, StoreFloor) }
    scene.floor.forEach { patch ->
        pr.floorRect(patch.x0, patch.y0, patch.x1, patch.y1)?.let { drawPath(it, patch.color.copy(alpha = 0.16f)) }
    }
    // Floor tiles: 1 m grid gives depth when walking
    val gridColor = Color.Black.copy(alpha = 0.05f)
    val gridWidth = max(1f, size.width / 900f)
    var gx = 1f
    while (gx < scene.width) {
        pr.segment(gx, 0f, 0f, gx, scene.depth, 0f)?.let { (a, b) -> drawLine(gridColor, a, b, gridWidth) }
        gx += 1f
    }
    var gy = 1f
    while (gy < scene.depth) {
        pr.segment(0f, gy, 0f, scene.width, gy, 0f)?.let { (a, b) -> drawLine(gridColor, a, b, gridWidth) }
        gy += 1f
    }

    // --- Route ------------------------------------------------------------------------------
    frame.laterLegs.forEach { later ->
        drawRibbon(pr, later.remainingPoints(0f), 0.15f, RouteBlue.copy(alpha = 0.35f), z = 0.004f)
    }
    val leg = frame.leg
    if (leg != null && leg.length > 0.05f) {
        val ahead = leg.remainingPoints(frame.progress)
        drawRibbon(pr, ahead, 0.25f, RouteBlueDark, z = 0.008f)
        drawRibbon(pr, ahead, 0.19f, RouteBlue, z = 0.010f)
        drawChevrons(pr, leg, frame.progress, frame.seconds)
        frame.nextManeuver?.takeIf { it.type != ManeuverType.ARRIVE && it.type != ManeuverType.DEPART }
            ?.let { drawTurnArrow(pr, leg, it) }
    }

    // Destination ring on the floor (pulsing)
    frame.destination?.let { d ->
        val pulse = (sin(frame.seconds * 3f) + 1f) / 2f
        drawFloorDisc(pr, d.x, d.y, 0.32f + 0.22f * pulse, DestinationRed.copy(alpha = 0.18f + 0.12f * (1 - pulse)), 0.012f)
        drawFloorDisc(pr, d.x, d.y, 0.16f, DestinationRed.copy(alpha = 0.85f), 0.014f)
    }

    // Customer halo on the floor (drawn before shelves so a shelf can cover it)
    val puckCam = pr.toCamera(frame.userX, frame.userY, 0.3f)
    val puckScreen = if (frame.showPuck && puckCam.z > Projector.NEAR) pr.screen(puckCam) else null
    if (frame.showPuck) {
        val haloAlpha = if (frame.puckConfident) 0.16f else 0.10f
        val haloRadius = if (frame.puckConfident) 0.75f else 1.4f
        drawFloorDisc(pr, frame.userX, frame.userY, haloRadius, RouteBlue.copy(alpha = haloAlpha), 0.016f)
    }

    // --- Walls and shelves (far to near) ------------------------------------------------------
    val camX = frame.pose.x
    val camY = frame.pose.y
    val camInside = camX in 0f..scene.width && camY in 0f..scene.depth
    val (frontWalls, backWalls) = scene.walls.partition { wall -> !camInside && separates(wall, camX, camY, scene) }
    backWalls.forEach { drawWall(pr, it, WallColor.copy(alpha = 0.92f)) }

    val sorted = scene.shelves.sortedByDescending { hypot(it.centerX - camX, it.centerY - camY) }
    val focusScreen = puckScreen ?: frame.destination?.let { pr.project(it.x, it.y, 0.2f) }
    val focusDepth = if (puckScreen != null) puckCam.z
        else frame.destination?.let { pr.depth(it.x, it.y, 0.2f) } ?: Float.MAX_VALUE
    sorted.forEachIndexed { index, shelf ->
        drawShelf(pr, shelf, frame, index, focusScreen, focusDepth, text, hits)
    }
    frontWalls.forEach { drawWall(pr, it, WallColor.copy(alpha = 0.14f)) }

    // --- Hanging zone signs -------------------------------------------------------------------
    scene.signs
        .map { it to pr.depth(it.x, it.y, 2.2f) }
        .filter { it.second > 0.9f }
        .sortedByDescending { it.second }
        .forEach { (sign, depth) -> drawSign(pr, sign, depth, text) }

    // --- Pins ---------------------------------------------------------------------------------
    frame.laterStops.forEach { (point, label) -> drawPin(pr, point, label, small = true, checkout = false, text = text) }
    frame.destination?.let { d ->
        drawPin(pr, d, frame.destinationLabel ?: "", small = false, checkout = frame.destinationIsCheckout, text = text, bob = sin(frame.seconds * 2.2f) * 0.05f)
    }

    // --- Customer arrow -----------------------------------------------------------------------
    if (frame.showPuck) drawPuck(pr, frame.userX, frame.userY, frame.userHeading, frame.puckConfident)
}

/** Whether a store wall lies between the camera (outside the store) and the store itself. */
private fun separates(wall: SceneWall, camX: Float, camY: Float, scene: StoreScene): Boolean {
    val horizontal = abs(wall.y1 - wall.y2) < 0.01f
    val vertical = abs(wall.x1 - wall.x2) < 0.01f
    return when {
        horizontal && wall.y1 <= 0.01f -> camY < 0f
        horizontal && wall.y1 >= scene.depth - 0.01f -> camY > scene.depth
        vertical && wall.x1 <= 0.01f -> camX < 0f
        vertical && wall.x1 >= scene.width - 0.01f -> camX > scene.width
        else -> false
    }
}

private fun DrawScope.drawWall(pr: Projector, wall: SceneWall, color: Color) {
    val h = StoreScene.WALL_HEIGHT
    pr.polygon(floatArrayOf(wall.x1, wall.y1, 0f, wall.x2, wall.y2, 0f, wall.x2, wall.y2, h, wall.x1, wall.y1, h))
        ?.let { drawPath(it, color) }
    pr.segment(wall.x1, wall.y1, h, wall.x2, wall.y2, h)?.let { (a, b) ->
        drawLine(Color(0xFF9AA5B1).copy(alpha = color.alpha), a, b, max(1.5f, size.width / 500f))
    }
}

/** Polyline drawn as a flat ribbon on the floor with round joins. */
private fun DrawScope.drawRibbon(pr: Projector, pts: List<Pair<Float, Float>>, halfWidth: Float, color: Color, z: Float) {
    if (pts.size < 2) return
    for ((a, b) in pts.zipWithNext()) {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val len = hypot(dx, dy)
        if (len < 0.001f) continue
        val nx = -dy / len * halfWidth
        val ny = dx / len * halfWidth
        pr.polygon(
            floatArrayOf(
                a.first + nx, a.second + ny, z, b.first + nx, b.second + ny, z,
                b.first - nx, b.second - ny, z, a.first - nx, a.second - ny, z,
            ),
        )?.let { drawPath(it, color) }
    }
    pts.drop(1).forEach { (x, y) -> drawFloorDisc(pr, x, y, halfWidth, color, z) }
}

private fun DrawScope.drawFloorDisc(pr: Projector, x: Float, y: Float, r: Float, color: Color, z: Float, sides: Int = 18) {
    val xyz = FloatArray(sides * 3)
    for (i in 0 until sides) {
        val a = (2 * PI * i / sides).toFloat()
        xyz[i * 3] = x + cos(a) * r
        xyz[i * 3 + 1] = y + sin(a) * r
        xyz[i * 3 + 2] = z
    }
    pr.polygon(xyz)?.let { drawPath(it, color) }
}

/** Floor polygon in local coordinates (forward, left) around (x, y) facing [heading]. */
private fun localPolygon(x: Float, y: Float, heading: Float, z: Float, local: FloatArray): FloatArray {
    val fx = cos(heading)
    val fy = sin(heading)
    // "left" of the walking direction; y grows to the front, so left = (fy, -fx)
    val lx = fy
    val ly = -fx
    val n = local.size / 2
    return FloatArray(n * 3).also { out ->
        for (i in 0 until n) {
            val f = local[i * 2]
            val l = local[i * 2 + 1]
            out[i * 3] = x + fx * f + lx * l
            out[i * 3 + 1] = y + fy * f + ly * l
            out[i * 3 + 2] = z
        }
    }
}

private val CHEVRON = floatArrayOf(0.11f, 0f, -0.04f, 0.13f, -0.09f, 0.13f, 0.03f, 0f, -0.09f, -0.13f, -0.04f, -0.13f)

/** White chevrons that move along the route, like the animated arrows of a live navigation. */
private fun DrawScope.drawChevrons(pr: Projector, leg: RoutePolyline, progress: Float, seconds: Float) {
    val spacing = 0.8f
    val phase = (seconds * 0.9f) % spacing
    var s = progress + 0.35f + phase
    while (s < leg.length - 0.25f) {
        val (x, y) = leg.pointAt(s)
        val heading = leg.headingAt(s) ?: break
        pr.polygon(localPolygon(x, y, heading, 0.012f, CHEVRON))?.let { drawPath(it, Color.White.copy(alpha = 0.85f)) }
        s += spacing
    }
}

/** Large white arrow on the floor at the next corner, showing which way to turn. */
private fun DrawScope.drawTurnArrow(pr: Projector, leg: RoutePolyline, m: Maneuver) {
    val inHeading = leg.headingAt(m.atMetres - 0.05f) ?: return
    val outHeading = leg.headingAt(m.atMetres + 0.05f) ?: return
    val before = 0.75f
    val after = min(0.6f, m.metresAfter.coerceAtLeast(0.3f))
    val sx = m.x - cos(inHeading) * before
    val sy = m.y - sin(inHeading) * before
    val ex = m.x + cos(outHeading) * (after - 0.18f)
    val ey = m.y + sin(outHeading) * (after - 0.18f)
    val pts = listOf(sx to sy, m.x to m.y, ex to ey)
    drawRibbon(pr, pts, 0.075f, Color.White, z = 0.014f)
    pr.polygon(localPolygon(ex, ey, outHeading, 0.015f, floatArrayOf(0.26f, 0f, 0f, 0.17f, 0f, -0.17f)))
        ?.let { drawPath(it, Color.White) }
}

private fun shade(color: Color, factor: Float): Color =
    Color((color.red * factor).coerceIn(0f, 1f), (color.green * factor).coerceIn(0f, 1f), (color.blue * factor).coerceIn(0f, 1f), color.alpha)

private val PRODUCT_COLORS = listOf(
    Color(0xFFE53935), Color(0xFFFFB300), Color(0xFF43A047), Color(0xFF1E88E5),
    Color(0xFF8E24AA), Color(0xFFF4511E), Color(0xFF00897B), Color(0xFFFDD835),
)

private fun DrawScope.drawShelf(
    pr: Projector,
    shelf: SceneShelf,
    frame: SceneFrame,
    seed: Int,
    focusScreen: Offset?,
    focusDepth: Float,
    text: TextMeasurer,
    hits: MutableList<ShelfHit>,
) {
    val h = shelf.height
    val camX = frame.pose.x
    val camY = frame.pose.y
    val camZ = frame.pose.z

    // Screen bounds from the 8 corners
    var left = Float.MAX_VALUE
    var top = Float.MAX_VALUE
    var right = -Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE
    var visibleCorners = 0
    for (x in floatArrayOf(shelf.x0, shelf.x1)) for (y in floatArrayOf(shelf.y0, shelf.y1)) for (z in floatArrayOf(0f, h)) {
        pr.project(x, y, z)?.let {
            visibleCorners++
            left = min(left, it.x); right = max(right, it.x); top = min(top, it.y); bottom = max(bottom, it.y)
        }
    }
    if (visibleCorners == 0) return
    val depth = pr.depth(shelf.centerX, shelf.centerY, h / 2f)
    val bounds = Rect(left, top, right, bottom)
    if (right < 0 || left > size.width || bottom < 0 || top > size.height) return

    // Fade a shelf that hides the customer or the destination, as Google Maps does with buildings.
    val hidesFocus = focusScreen != null && depth < focusDepth && visibleCorners == 8 && bounds.contains(focusScreen)
    val alpha = if (hidesFocus) 0.38f else 1f
    val isTarget = shelf === frame.targetShelf
    val isSelected = shelf === frame.selectedShelf
    val base = lerp(shelf.color, Color.White, 0.30f).copy(alpha = alpha)

    data class Face(val side: Side?, val xyz: FloatArray, val light: Float, val cx: Float, val cy: Float, val nx: Float, val ny: Float)
    val faces = listOf(
        Face(Side.N, floatArrayOf(shelf.x0, shelf.y0, 0f, shelf.x1, shelf.y0, 0f, shelf.x1, shelf.y0, h, shelf.x0, shelf.y0, h), 0.90f, shelf.centerX, shelf.y0, 0f, -1f),
        Face(Side.E, floatArrayOf(shelf.x1, shelf.y0, 0f, shelf.x1, shelf.y1, 0f, shelf.x1, shelf.y1, h, shelf.x1, shelf.y0, h), 0.76f, shelf.x1, shelf.centerY, 1f, 0f),
        Face(Side.S, floatArrayOf(shelf.x1, shelf.y1, 0f, shelf.x0, shelf.y1, 0f, shelf.x0, shelf.y1, h, shelf.x1, shelf.y1, h), 0.84f, shelf.centerX, shelf.y1, 0f, 1f),
        Face(Side.W, floatArrayOf(shelf.x0, shelf.y1, 0f, shelf.x0, shelf.y0, 0f, shelf.x0, shelf.y0, h, shelf.x0, shelf.y1, h), 0.70f, shelf.x0, shelf.centerY, -1f, 0f),
    )
    val outline = shade(shelf.color, 0.55f).copy(alpha = 0.55f * alpha)
    val lineWidth = max(1f, size.width / 700f)
    faces.forEach { face ->
        val facing = (camX - face.cx) * face.nx + (camY - face.cy) * face.ny
        if (facing <= 0f) return@forEach
        val path = pr.polygon(face.xyz) ?: return@forEach
        drawPath(path, shade(base, face.light))
        val front = shelf.front
        if (front != null && face.side == front) drawProducts(pr, shelf, front, seed, alpha)
        else {
            // Shelf boards on the other sides
            for (level in floatArrayOf(0.35f, 0.7f, 1.05f)) {
                val p = face.xyz
                pr.segment(p[0], p[1], level, p[3], p[4], level)?.let { (a, b) -> drawLine(outline, a, b, lineWidth) }
            }
        }
        drawPath(path, outline, style = Stroke(lineWidth))
    }
    if (camZ > h) {
        pr.polygon(floatArrayOf(shelf.x0, shelf.y0, h, shelf.x1, shelf.y0, h, shelf.x1, shelf.y1, h, shelf.x0, shelf.y1, h))?.let { topPath ->
            drawPath(topPath, lerp(base, Color.White, 0.25f).copy(alpha = alpha))
            if (isTarget || isSelected) {
                val pulse = (sin(frame.seconds * 4f) + 1f) / 2f
                val c = if (isTarget) Color(0xFFFFB300) else RouteBlue
                drawPath(topPath, c.copy(alpha = 0.35f + 0.35f * pulse))
                drawPath(topPath, c, style = Stroke(width = lineWidth * 3, join = StrokeJoin.Round))
            } else {
                drawPath(topPath, outline, style = Stroke(lineWidth))
            }
        }
    }
    hits += ShelfHit(bounds, depth, shelf)

    // Section code on top of the shelf
    if (shelf.label.isNotEmpty() && depth > 0.4f && (depth < 8f || isTarget || isSelected)) {
        val anchor = pr.project(shelf.centerX, shelf.centerY, h + 0.12f) ?: return
        val px = (pr.scaleAt(depth) * 0.20f).coerceIn(9f * density, 22f * density)
        drawChipLabel(
            text, shelf.label, anchor,
            fontPx = px,
            background = if (isTarget) Color(0xFFFFB300) else Color.White.copy(alpha = 0.9f * alpha),
            foreground = if (isTarget) Color.Black else shade(shelf.color, 0.5f).copy(alpha = alpha),
        )
    }
}

/** Rows of coloured "products" on the pickup side of a shelf. */
private fun DrawScope.drawProducts(pr: Projector, shelf: SceneShelf, side: Side, seed: Int, alpha: Float) {
    val alongX = side == Side.N || side == Side.S
    val start = if (alongX) shelf.x0 else shelf.y0
    val end = if (alongX) shelf.x1 else shelf.y1
    val fixed = when (side) {
        Side.N -> shelf.y0 - 0.005f
        Side.S -> shelf.y1 + 0.005f
        Side.W -> shelf.x0 - 0.005f
        Side.E -> shelf.x1 + 0.005f
    }
    val levels = floatArrayOf(0.08f, 0.43f, 0.78f)
    val count = 5
    val step = (end - start) / count
    levels.forEachIndexed { row, z0 ->
        for (i in 0 until count) {
            val a = start + step * i + step * 0.1f
            val b = start + step * (i + 1) - step * 0.1f
            val top = z0 + 0.24f
            val xyz = if (alongX) floatArrayOf(a, fixed, z0, b, fixed, z0, b, fixed, top, a, fixed, top)
                else floatArrayOf(fixed, a, z0, fixed, b, z0, fixed, b, top, fixed, a, top)
            val color = PRODUCT_COLORS[(seed * 7 + row * 3 + i * 5) % PRODUCT_COLORS.size]
            pr.polygon(xyz)?.let { drawPath(it, lerp(color, Color.White, 0.15f).copy(alpha = alpha)) }
        }
        // shelf board under the row
        val boardZ = z0 - 0.02f
        val board = if (alongX) pr.segment(start, fixed, boardZ, end, fixed, boardZ)
            else pr.segment(fixed, start, boardZ, fixed, end, boardZ)
        board?.let { (p, q) -> drawLine(Color(0xFF5F6B73).copy(alpha = alpha), p, q, max(1.5f, size.width / 500f)) }
    }
}

private fun DrawScope.drawSign(pr: Projector, sign: SceneSign, depth: Float, text: TextMeasurer) {
    val anchor = pr.project(sign.x, sign.y, 2.25f) ?: return
    val px = (pr.scaleAt(depth) * 0.17f).coerceIn(8f * density, 20f * density)
    // Hanging wires
    pr.project(sign.x, sign.y, StoreScene.WALL_HEIGHT)?.let { topPoint ->
        drawLine(Color(0xFF78909C), topPoint, anchor, max(1f, size.width / 900f))
    }
    drawChipLabel(text, sign.text, anchor, fontPx = px, background = sign.color, foreground = Color.White, bold = true)
}

private fun DrawScope.drawChipLabel(
    text: TextMeasurer,
    label: String,
    center: Offset,
    fontPx: Float,
    background: Color,
    foreground: Color,
    bold: Boolean = true,
) {
    val fontSp = (fontPx / density / fontScale).toInt().coerceAtLeast(7)
    val layout = text.measure(
        label,
        TextStyle(color = foreground, fontSize = fontSp.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold),
        maxLines = 1,
    )
    val padH = fontPx * 0.45f
    val padV = fontPx * 0.18f
    val w = layout.size.width + padH * 2
    val h = layout.size.height + padV * 2
    val topLeft = Offset(center.x - w / 2f, center.y - h / 2f)
    drawRoundRect(Color.Black.copy(alpha = 0.12f * background.alpha), topLeft + Offset(0f, h * 0.08f), Size(w, h), CornerRadius(h / 2f))
    drawRoundRect(background, topLeft, Size(w, h), CornerRadius(h / 2f))
    drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
}

/** Map pin standing on the floor: pole + round head with the stop label. */
private fun DrawScope.drawPin(
    pr: Projector,
    point: MapPoint,
    label: String,
    small: Boolean,
    checkout: Boolean,
    text: TextMeasurer,
    bob: Float = 0f,
) {
    val headZ = (if (small) 1.75f else 2.0f) + bob
    val base = pr.project(point.x, point.y, 0f) ?: return
    val head = pr.project(point.x, point.y, headZ) ?: return
    val depth = pr.depth(point.x, point.y, headZ)
    if (depth < 0.5f) return
    val color = when {
        small -> Color(0xFF5E7C99)
        checkout -> Color(0xFF5D4037)
        else -> DestinationRed
    }
    val radius = (pr.scaleAt(depth) * (if (small) 0.13f else 0.2f)).coerceIn(7f * density, 26f * density)
    drawLine(color.copy(alpha = 0.8f), base, head, max(2f, radius * 0.18f), cap = StrokeCap.Round)
    drawCircle(Color.Black.copy(alpha = 0.15f), radius * 1.08f, head + Offset(0f, radius * 0.12f))
    drawCircle(Color.White, radius * 1.12f, head)
    drawCircle(color, radius, head)
    val short = if (small || label.length <= 3) label else ""
    if (short.isNotEmpty()) {
        val layout = text.measure(
            short,
            TextStyle(color = Color.White, fontSize = (radius * 0.9f / density / fontScale).toInt().coerceAtLeast(7).sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        drawText(layout, topLeft = Offset(head.x - layout.size.width / 2f, head.y - layout.size.height / 2f))
    } else {
        drawCircle(Color.White, radius * 0.38f, head)
    }
    if (!small && label.length > 3) {
        drawChipLabel(
            text, label, head - Offset(0f, radius * 2.1f), fontPx = radius * 0.75f,
            background = Color.White, foreground = color,
        )
    }
}

private val PUCK = floatArrayOf(0.42f, 0f, -0.28f, 0.3f, -0.12f, 0f, -0.28f, -0.3f)
private val PUCK_BORDER = floatArrayOf(0.54f, 0f, -0.36f, 0.39f, -0.15f, 0f, -0.36f, -0.39f)

/** Navigation arrow on the floor, pointing in the walking direction. */
private fun DrawScope.drawPuck(pr: Projector, x: Float, y: Float, heading: Float, confident: Boolean) {
    pr.polygon(localPolygon(x, y + 0.04f, heading, 0.02f, PUCK_BORDER))?.let { drawPath(it, Color.Black.copy(alpha = 0.18f)) }
    pr.polygon(localPolygon(x, y, heading, 0.03f, PUCK_BORDER))?.let { drawPath(it, Color.White) }
    pr.polygon(localPolygon(x, y, heading, 0.035f, PUCK))?.let { drawPath(it, if (confident) RouteBlue else Color(0xFF8A9199)) }
}
