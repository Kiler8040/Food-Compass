package nl.fontys.foodcompass.domain.recipe

/** One ingredient found in a recipe, e.g. "200 g spaghetti" → (200.0, "g", "spaghetti"). */
data class Ingredient(
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
    /** The original text the ingredient came from (shown to the customer for confirmation). */
    val sourceText: String = name,
    /** Server amount as written: preserves fractions, ranges and other non-decimal values. */
    val rawQuantity: String? = null,
) {
    val quantityLabel: String?
        get() {
            val number = rawQuantity?.takeIf { it.isNotBlank() } ?: quantity?.let { q ->
                if (q % 1.0 == 0.0) q.toLong().toString() else "%.2f".format(java.util.Locale.ROOT, q).trimEnd('0').trimEnd('.')
            }
            return listOfNotNull(number, unit?.takeIf { it.isNotBlank() })
                .joinToString(" ").takeIf { it.isNotBlank() }
        }
}

/**
 * Recipe → ingredients. This is the seam for the Artificial Intelligence team: the app only
 * depends on this interface, so a trained model (on-device or on the store server) can replace
 * [RuleBasedIngredientExtractor] without touching any screen.
 */
interface IngredientExtractor {
    suspend fun extract(recipeText: String): List<Ingredient>
}

/**
 * Offline baseline extractor (no network, no AI service needed for the demo):
 *  1. Ingredient-style lines ("200 g spaghetti", "- 2 eggs", "1/2 cup milk", "salt and pepper")
 *     are parsed into quantity, unit and name.
 *  2. Free text ("Make pancakes with milk, eggs and flour") is scanned for words from
 *     [vocabulary] (the product keywords of the store).
 */
class RuleBasedIngredientExtractor(vocabulary: Collection<String>) : IngredientExtractor {

    private val vocabulary: List<String> = vocabulary
        .map { TextNormalizer.normalize(it, stripDescriptors = false) }
        .filter { it.isNotBlank() }
        .distinct()
        .sortedByDescending { it.length } // longest first: "olive oil" before "oil"

    override suspend fun extract(recipeText: String): List<Ingredient> = extractSync(recipeText)

    fun extractSync(recipeText: String): List<Ingredient> {
        val result = mutableListOf<Ingredient>()
        for (rawLine in recipeText.lines()) {
            val line = rawLine.trim().trimStart('-', '*', '•', '·', '–').trim()
            if (line.isEmpty()) continue
            val lower = line.lowercase()
            if (SECTION_HEADERS.any { lower.startsWith(it) } && line.length < 40) {
                if (STOP_HEADERS.any { lower.startsWith(it) }) break else continue
            }
            if (looksLikeIngredientLine(line)) {
                result += parseIngredientLine(line)
            } else {
                result += scanFreeText(line)
            }
        }
        return result
            .filter { it.name.isNotBlank() }
            .distinctBy { TextNormalizer.normalize(it.name) }
    }

    private fun looksLikeIngredientLine(line: String): Boolean {
        val words = line.split(WHITESPACE).size
        if (words > 9) return false
        if (line.endsWith('.') && words > 5) return false
        val firstWord = line.substringBefore(' ').lowercase()
        if (firstWord in COOKING_VERBS) return false
        return true
    }

    internal fun parseIngredientLine(line: String): List<Ingredient> {
        var text = line
            .substringBefore('(')          // "2 eggs (large)" → "2 eggs"
            .substringBefore(',')          // "3 cloves garlic, minced" → "3 cloves garlic"
            .replace(Regex("""\bto (taste|serve)\b""", RegexOption.IGNORE_CASE), "")
            .trim()

        // Quantity: "2", "1.5", "1,5", "1/2", "1 1/2", "½", "a", "an"
        var quantity: Double? = null
        QUANTITY.find(text)?.let { match ->
            quantity = parseQuantity(match.groupValues[1])
            text = text.substring(match.range.last + 1).trim()
        }
        if (quantity == null) {
            ARTICLE.find(text)?.let { match ->
                quantity = 1.0
                text = text.substring(match.range.last + 1).trim()
            }
        }

        // Unit: "g", "kg", "ml", "cups", "tbsp", "cloves", "pinch of" …
        var unit: String? = null
        val firstWord = text.substringBefore(' ').lowercase().trimEnd('.')
        if (firstWord in UNITS && text.contains(' ')) {
            unit = UNITS.getValue(firstWord)
            text = text.substringAfter(' ').trim()
        }
        text = text.removePrefix("of ").trim()

        // "salt and pepper" → two ingredients (only when there is no quantity in front)
        val names = if (quantity == null && text.contains(" and ")) text.split(" and ", " & ") else listOf(text)
        return names.map { it.trim() }.filter { it.isNotEmpty() }.map {
            Ingredient(name = it, quantity = quantity, unit = unit, sourceText = line)
        }
    }

    private fun scanFreeText(line: String): List<Ingredient> {
        var normalized = " ${TextNormalizer.normalize(line, stripDescriptors = false)} "
        val found = mutableListOf<Ingredient>()
        for (term in vocabulary) {
            if (normalized.contains(" $term ")) {
                found += Ingredient(name = term, sourceText = line)
                normalized = normalized.replace(" $term ", " ") // "olive oil" must not also yield "oil"
            }
        }
        return found
    }

    private fun parseQuantity(raw: String): Double? {
        val text = raw.trim().replace(',', '.')
        UNICODE_FRACTIONS.forEach { (symbol, value) ->
            if (text.endsWith(symbol)) {
                val whole = text.removeSuffix(symbol).trim().toDoubleOrNull() ?: 0.0
                return whole + value
            }
        }
        val parts = text.split(WHITESPACE)
        return parts.sumOf { part ->
            if (part.contains('/')) {
                val (a, b) = part.split('/', limit = 2)
                val den = b.toDoubleOrNull() ?: return null
                if (den == 0.0) return null
                (a.toDoubleOrNull() ?: return null) / den
            } else {
                part.toDoubleOrNull() ?: return null
            }
        }
    }

    private companion object {
        val WHITESPACE = Regex("""\s+""")
        val QUANTITY = Regex("""^((?:\d+(?:[.,]\d+)?\s*)?[½¼¾⅓⅔]|\d+\s+\d+/\d+|\d+/\d+|\d+(?:[.,]\d+)?)\s*(?:x\s+)?""")
        val ARTICLE = Regex("""^(?:a|an|one)\s+""", RegexOption.IGNORE_CASE)
        val UNICODE_FRACTIONS = listOf("½" to 0.5, "¼" to 0.25, "¾" to 0.75, "⅓" to 1.0 / 3, "⅔" to 2.0 / 3)

        val UNITS = mapOf(
            "g" to "g", "gr" to "g", "gram" to "g", "grams" to "g",
            "kg" to "kg", "kilo" to "kg", "kilos" to "kg",
            "ml" to "ml", "l" to "l", "litre" to "l", "liter" to "l", "litres" to "l", "liters" to "l", "dl" to "dl",
            "cup" to "cup", "cups" to "cup",
            "tbsp" to "tbsp", "tablespoon" to "tbsp", "tablespoons" to "tbsp", "el" to "tbsp",
            "tsp" to "tsp", "teaspoon" to "tsp", "teaspoons" to "tsp", "tl" to "tsp",
            "clove" to "clove", "cloves" to "clove",
            "pinch" to "pinch", "handful" to "handful", "slice" to "slice", "slices" to "slice",
            "can" to "can", "cans" to "can", "tin" to "can", "pack" to "pack", "packs" to "pack",
            "piece" to "pc", "pieces" to "pc", "pcs" to "pc", "bunch" to "bunch",
        )
        val SECTION_HEADERS = listOf(
            "ingredients", "for the", "you need", "method", "instructions", "directions",
            "preparation", "steps", "how to make",
        )
        val STOP_HEADERS = listOf("method", "instructions", "directions", "preparation", "steps", "how to make")
        val COOKING_VERBS = setOf(
            "preheat", "heat", "boil", "cook", "bake", "fry", "stir", "mix", "add", "serve", "chop",
            "cut", "place", "put", "pour", "whisk", "combine", "season", "drain", "bring", "let",
            "remove", "transfer", "melt", "make", "fold", "simmer", "beat", "toss", "top", "spread",
        )
    }
}
