package nl.fontys.foodcompass.ui.components

import nl.fontys.foodcompass.data.model.Product

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.ui.theme.DealOrange
import nl.fontys.foodcompass.ui.theme.DealOrangeContainer
import java.util.Locale
import kotlin.math.roundToInt

fun euro(value: Double): String = "€" + String.format(Locale.US, "%.2f", value)

fun formatMinutes(seconds: Int): String = "~" + formatDuration(seconds)

/** "45 s" under a minute (5 s steps), otherwise whole minutes: "3 min". */
fun formatDuration(seconds: Int): String =
    if (seconds < 60) "${(((seconds + 4) / 5) * 5).coerceIn(5, 55)} s"
    else "${(seconds / 60.0).roundToInt()} min"

fun metres(value: Float): String = "${value.roundToInt()} m"

/** Small orange "-35% · expires tomorrow" label used for every near-expiry deal. */
@Composable
fun DealBadge(deal: Deal, modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(
        color = DealOrangeContainer,
        contentColor = Color(0xFF4E1A00),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier,
    ) {
        Text(
            text = if (compact) "-${deal.discountPercent}%" else "-${deal.discountPercent}% · ${deal.expiryLabel}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun DealPrice(deal: Deal) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            euro(deal.discountedPrice),
            color = DealOrange,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            euro(deal.product.price),
            style = MaterialTheme.typography.bodySmall,
            textDecoration = TextDecoration.LineThrough,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Coloured dot + zone name + shelf, e.g. "● Dairy & Eggs · Shelf D2". */
@Composable
fun ZoneLabel(zone: Zone?, shelfName: String?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .background(zone?.let { Color(it.color) } ?: Color.Gray, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            listOfNotNull(zone?.name, shelfName).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun QuantityStepper(quantity: Int, onDecrease: () -> Unit, onIncrease: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = onDecrease, modifier = Modifier.size(32.dp)) {
            Text("−", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "$quantity",
            modifier = Modifier.width(28.dp),
            style = MaterialTheme.typography.titleSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        FilledTonalIconButton(onClick = onIncrease, modifier = Modifier.size(32.dp)) {
            Text("+", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (subtitle != null) {
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("🧭", style = MaterialTheme.typography.displayMedium)
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        actions()
    }
}

/** Picture of a product, chosen by the app from the product's name and category (the server sends none). */
fun productIcon(product: Product): String = productEmoji(product.name, product.category)


/**
 * Picture for a product without photos: a food emoji by product name, else by category.
 * Only emoji up to Unicode 11 (Android 9+), so no empty boxes on older phones.
 */
fun productEmoji(name: String, category: String): String {
    val n = name.lowercase()
    val byName = listOf(
        "ice cream" to "🍨", "pizza" to "🍕", "salmon" to "🐟", "berries" to "🍓", "peas" to "🥦",
        "orange juice" to "🍊", "water" to "💧", "cola" to "🥤", "tomato sauce" to "🥫", "olive oil" to "🍶",
        "milk" to "🥛", "yogurt" to "🥛", "bread" to "🍞", "rolls" to "🥐", "cheese" to "🧀", "eggs" to "🥚",
        "bacon" to "🥓", "chicken" to "🍗", "beef" to "🥩", "apple" to "🍎", "banana" to "🍌",
        "tomato" to "🍅", "cucumber" to "🥒", "potato" to "🥔", "carrot" to "🥕", "lettuce" to "🥬",
        "pasta" to "🍝", "rice" to "🍚", "cereal" to "🥣", "oats" to "🥣", "coffee" to "☕", "tea" to "🍵",
        "chocolate" to "🍫", "cookie" to "🍪", "salt" to "🧂", "pepper" to "🌶️",
    )
    return byName.firstOrNull { n.contains(it.first) }?.second ?: categoryEmoji(category)
}

fun categoryEmoji(category: String): String = when (category) {
    "Dairy" -> "🥛"
    "Eggs" -> "🥚"
    "Cheese" -> "🧀"
    "Bakery" -> "🍞"
    "Meat" -> "🥩"
    "Fish" -> "🐟"
    "Fruit" -> "🍎"
    "Vegetables" -> "🥕"
    "Pasta & Rice" -> "🍝"
    "Sauces & Oil" -> "🥫"
    "Breakfast" -> "🥣"
    "Hot drinks" -> "☕"
    "Drinks" -> "🥤"
    "Baking & Spices" -> "🧂"
    "Sweets" -> "🍫"
    "Frozen" -> "🍨"
    else -> "🛒"
}
