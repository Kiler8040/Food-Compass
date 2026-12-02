package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.fontys.foodcompass.domain.navigation.ManeuverType
import nl.fontys.foodcompass.domain.navigation.TargetSide
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A few Material icons that are not in material-icons-core (path data from Material Icons). */
object NavIcons {
    private fun icon(name: String, vararg paths: String) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black)) }
        }.build()

    val Pause = icon("Pause", "M6,19h4V5H6v14zM14,5v14h4V5h-4z")
    val Stop = icon("Stop", "M6,6h12v12H6z")
    val Visibility = icon(
        "Visibility",
        "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z",
    )
    val VolumeUp = icon(
        "VolumeUp",
        "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z",
    )
    val VolumeOff = icon(
        "VolumeOff",
        "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 0.05,-0.63zM19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51C20.63,14.91 21,13.5 21,12c0,-4.28 -2.99,-7.86 -7,-8.77v2.06c2.89,0.86 5,3.54 5,6.71zM4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06c1.38,-0.31 2.63,-0.95 3.69,-1.81L19.73,21 21,19.73l-9,-9L4.27,3zM12,4L9.91,6.09 12,8.18V4z",
    )
    val MyLocation = icon(
        "MyLocation",
        "M12,8c-2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4 -1.79,-4 -4,-4zM20.94,11c-0.46,-4.17 -3.77,-7.48 -7.94,-7.94V1h-2v2.06C6.83,3.52 3.52,6.83 3.06,11H1v2h2.06c0.46,4.17 3.77,7.48 7.94,7.94V23h2v-2.06c4.17,-0.46 7.48,-3.77 7.94,-7.94H23v-2h-2.06zM12,19c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z",
    )
    val Explore = icon(
        "Explore",
        "M12,10.9c-0.61,0 -1.1,0.49 -1.1,1.1s0.49,1.1 1.1,1.1c0.61,0 1.1,-0.49 1.1,-1.1s-0.49,-1.1 -1.1,-1.1zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM14.19,14.19L6,18l3.81,-8.19L18,6l-3.81,8.19z",
    )
    val DirectionsWalk = icon(
        "DirectionsWalk",
        "M13.5,5.5c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM9.8,8.9L7,23h2.1l1.8,-8 2.1,2v6h2v-7.5l-2.1,-2 0.6,-3C14.8,12 16.8,13 19,13v-2c-1.9,0 -3.5,-1 -4.3,-2.4l-1,-1.6c-0.4,-0.6 -1,-1 -1.7,-1 -0.3,0 -0.5,0.1 -0.8,0.1L6,8.3V13h2V9.6l1.8,-0.7",
    )
    val LocalOffer = icon(
        "LocalOffer",
        "M21.41,11.58l-9,-9C12.05,2.22 11.55,2 11,2H4c-1.1,0 -2,0.9 -2,2v7c0,0.55 0.22,1.05 0.59,1.42l9,9c0.36,0.36 0.86,0.58 1.41,0.58 0.55,0 1.05,-0.22 1.41,-0.59l7,-7c0.37,-0.36 0.59,-0.86 0.59,-1.41 0,-0.55 -0.23,-1.06 -0.59,-1.42zM5.5,7C4.67,7 4,6.33 4,5.5S4.67,4 5.5,4 7,4.67 7,5.5 6.33,7 5.5,7z",
    )
    val Restaurant = icon(
        "Restaurant",
        "M11,9H9V2H7v7H5V2H3v7c0,2.12 1.66,3.84 3.75,3.97V22h2.5v-9.03C11.34,12.84 13,11.12 13,9V2h-2v7zM16,6v8h2.5v8H21V2c-2.76,0 -5,2.24 -5,4z",
    )
    val Navigation = icon("Navigation", "M12,2L4.5,20.29l0.71,0.71L12,18l6.79,3 0.71,-0.71z")
    val Layers = icon(
        "Layers",
        "M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27 -7.38,5.74zM12,16l7.36,-5.73L21,9l-9,-7 -9,7 1.63,1.27L12,16z",
    )
}

/** Turn arrow as drawn in a navigation banner. */
@Composable
fun ManeuverGlyph(type: ManeuverType, side: TargetSide?, modifier: Modifier = Modifier, size: Dp = 40.dp, color: Color = Color.White) {
    Canvas(modifier.size(size)) { drawManeuver(type, side, color) }
}

private fun DrawScope.drawManeuver(type: ManeuverType, side: TargetSide?, color: Color) {
    val w = size.width
    fun p(x: Float, y: Float) = Offset(x * w, y * w)
    val points: List<Offset> = when (type) {
        ManeuverType.DEPART, ManeuverType.STRAIGHT -> listOf(p(0.5f, 0.92f), p(0.5f, 0.2f))
        ManeuverType.LEFT -> listOf(p(0.66f, 0.92f), p(0.66f, 0.45f), p(0.2f, 0.45f))
        ManeuverType.RIGHT -> listOf(p(0.34f, 0.92f), p(0.34f, 0.45f), p(0.8f, 0.45f))
        ManeuverType.SLIGHT_LEFT -> listOf(p(0.62f, 0.92f), p(0.62f, 0.6f), p(0.3f, 0.24f))
        ManeuverType.SLIGHT_RIGHT -> listOf(p(0.38f, 0.92f), p(0.38f, 0.6f), p(0.7f, 0.24f))
        ManeuverType.SHARP_LEFT -> listOf(p(0.68f, 0.92f), p(0.68f, 0.3f), p(0.28f, 0.68f))
        ManeuverType.SHARP_RIGHT -> listOf(p(0.32f, 0.92f), p(0.32f, 0.3f), p(0.72f, 0.68f))
        ManeuverType.U_TURN -> buildList {
            add(p(0.66f, 0.92f)); add(p(0.66f, 0.42f))
            for (i in 1..8) {
                val a = Math.PI * i / 8
                add(p((0.5f + 0.16f * cos(a)).toFloat(), (0.42f - 0.16f * sin(a)).toFloat()))
            }
            add(p(0.34f, 0.7f))
        }
        ManeuverType.ARRIVE -> emptyList()
    }
    val stroke = w * 0.13f
    if (type == ManeuverType.ARRIVE) {
        // Destination pin, shifted to the side the shelf is on
        val dx = when (side) { TargetSide.LEFT -> -0.16f; TargetSide.RIGHT -> 0.16f; else -> 0f }
        val c = p(0.5f + dx, 0.36f)
        val pin = Path().apply {
            moveTo(c.x, c.y + w * 0.5f)
            lineTo(c.x - w * 0.2f, c.y + w * 0.1f)
            lineTo(c.x + w * 0.2f, c.y + w * 0.1f)
            close()
        }
        drawPath(pin, color)
        drawCircle(color, w * 0.24f, c)
        drawCircle(Color.Black.copy(alpha = 0.25f), w * 0.09f, c)
        if (side == TargetSide.LEFT || side == TargetSide.RIGHT) {
            val x = if (side == TargetSide.LEFT) 0.86f else 0.14f
            drawLine(color.copy(alpha = 0.6f), p(x, 0.92f), p(x, 0.2f), stroke * 0.6f, StrokeCap.Round)
        }
        return
    }
    val stem = points.dropLast(1) + points.last().let { last ->
        val prev = points[points.size - 2]
        val a = atan2(last.y - prev.y, last.x - prev.x)
        Offset(last.x - cos(a) * w * 0.16f, last.y - sin(a) * w * 0.16f)
    }
    val path = Path().apply {
        moveTo(stem.first().x, stem.first().y)
        stem.drop(1).forEach { lineTo(it.x, it.y) }
    }
    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Butt, join = StrokeJoin.Round))
    val tip = points.last()
    val prev = points[points.size - 2]
    val a = atan2(tip.y - prev.y, tip.x - prev.x)
    val head = Path().apply {
        moveTo(tip.x + cos(a) * w * 0.04f, tip.y + sin(a) * w * 0.04f)
        val back = w * 0.24f
        val half = w * 0.2f
        val bx = tip.x - cos(a) * back
        val by = tip.y - sin(a) * back
        lineTo(bx + sin(a) * half, by - cos(a) * half)
        lineTo(bx - sin(a) * half, by + cos(a) * half)
        close()
    }
    drawPath(head, color)
}
