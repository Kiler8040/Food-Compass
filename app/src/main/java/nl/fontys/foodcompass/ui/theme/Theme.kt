package nl.fontys.foodcompass.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val FcGreen = Color(0xFF1B5E20)
val FcGreenLight = Color(0xFF4C8C4A)
val FcAmber = Color(0xFFFFB300)
/** Colour used everywhere for near-expiry deals, so customers learn to recognise it. */
val DealOrange = Color(0xFFE65100)
val DealOrangeContainer = Color(0xFFFFE0B2)
val PositionBlue = Color(0xFF1565C0)

private val LightColors = lightColorScheme(
    primary = FcGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8E6C9),
    onPrimaryContainer = Color(0xFF0A3D12),
    secondary = Color(0xFF5D4037),
    secondaryContainer = Color(0xFFFFECB3),
    onSecondaryContainer = Color(0xFF3E2723),
    tertiary = DealOrange,
    tertiaryContainer = DealOrangeContainer,
    onTertiaryContainer = Color(0xFF4E1A00),
    background = Color(0xFFF7F9F4),
    surface = Color(0xFFF7F9F4),
    surfaceVariant = Color(0xFFE3E8DF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8BD18A),
    onPrimary = Color(0xFF00390A),
    primaryContainer = Color(0xFF1B5E20),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFFD7CCC8),
    secondaryContainer = Color(0xFF4E342E),
    tertiary = Color(0xFFFFB74D),
    tertiaryContainer = Color(0xFF7A2E00),
    onTertiaryContainer = Color(0xFFFFE0B2),
)

private val AppShapes = Shapes(
    small = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
)

@Composable
fun FoodCompassTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Brand colours on purpose (no dynamic colour), so the deal/route colours stay recognisable.
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        content = content,
    )
}
