package nl.fontys.foodcompass.domain.recipe

import nl.fontys.foodcompass.data.model.Product
import kotlin.math.max
import kotlin.math.min

/** Result of matching one ingredient to the store's products. */
sealed interface MatchResult {
    val ingredient: Ingredient

    data class Matched(override val ingredient: Ingredient, val product: Product, val confidence: Float) : MatchResult

    /** Several products fit equally well ("pasta" → spaghetti or penne): the customer must choose. */
    data class Ambiguous(override val ingredient: Ingredient, val candidates: List<Product>) : MatchResult

    /** Nothing in this store fits: the customer must confirm or search manually. */
    data class Unmatched(override val ingredient: Ingredient) : MatchResult
}

/**
 * Ingredient → product matching ("Ingredient-to-Product Matching", Must Have in the AI advice).
 * Scores every product by its name and keywords:
 *  exact keyword = 1.0 · keyword contained in ingredient ≈ 0.85–0.95 · ingredient contained in keyword = 0.7 ·
 *  otherwise string similarity (typos such as "spagetti").
 */
class ProductMatcher(private val products: List<Product>) {

    private val index: List<Pair<Product, List<String>>> = products.map { p ->
        // Keys keep their descriptors: "chopped tomatoes" (passata) must stay different from "tomatoes".
        p to (p.keywords + p.name).map { TextNormalizer.normalize(it, stripDescriptors = false) }
            .filter { it.isNotBlank() }
            .distinct()
    }

    /** Best score of the query as written and without cooking adjectives ("ripe", "fresh", …). */
    private fun bestScore(name: String, keys: List<String>): Float {
        val full = TextNormalizer.normalize(name, stripDescriptors = false)
        val stripped = TextNormalizer.normalize(name)
        return keys.maxOf { key -> max(score(full, key), if (stripped.isBlank()) 0f else score(stripped, key) * STRIPPED_PENALTY) }
    }

    fun match(ingredient: Ingredient): MatchResult {
        if (TextNormalizer.normalize(ingredient.name, stripDescriptors = false).isBlank()) {
            return MatchResult.Unmatched(ingredient)
        }

        val scored = index
            .map { (product, keys) -> product to bestScore(ingredient.name, keys) }
            .filter { it.second >= MIN_SCORE }
            .sortedByDescending { it.second }

        val best = scored.firstOrNull() ?: return MatchResult.Unmatched(ingredient)
        val ties = scored.filter { best.second - it.second <= TIE_MARGIN }
        return if (ties.size > 1) {
            MatchResult.Ambiguous(ingredient, ties.take(MAX_CANDIDATES).map { it.first })
        } else {
            MatchResult.Matched(ingredient, best.first, best.second)
        }
    }

    fun matchAll(ingredients: List<Ingredient>): List<MatchResult> = ingredients.map(::match)

    /** Search box: products whose name, keyword or category contains the query. */
    fun search(query: String): List<Product> {
        val q = TextNormalizer.normalize(query, stripDescriptors = false)
        if (q.isBlank()) return products
        return index
            .map { (product, keys) ->
                val categoryHit = TextNormalizer.normalize(product.category, stripDescriptors = false).contains(q)
                val s = max(bestScore(query, keys), if (categoryHit) 0.6f else 0f)
                val prefix = if (keys.any { k -> k.split(' ').any { it.startsWith(q) } }) 0.75f else 0f
                product to max(s, prefix)
            }
            .filter { it.second >= 0.55f }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    internal fun score(query: String, key: String): Float {
        if (query == key) return 1f
        val qTokens = query.split(' ').toSet()
        val kTokens = key.split(' ').toSet()
        if (qTokens.containsAll(kTokens)) {
            // "fresh basil leaves" contains "basil"; longer keys are more specific → higher score
            return 0.85f + 0.1f * (kTokens.size.toFloat() / qTokens.size)
        }
        if (kTokens.containsAll(qTokens)) return 0.7f
        return similarity(query, key) * 0.85f
    }

    private fun similarity(a: String, b: String): Float {
        val longest = max(a.length, b.length)
        if (longest == 0) return 1f
        return 1f - levenshtein(a, b).toFloat() / longest
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    private companion object {
        const val MIN_SCORE = 0.6f
        const val TIE_MARGIN = 0.02f
        const val MAX_CANDIDATES = 4
        /** Prefer the text as written: "chopped tomatoes" → passata, not fresh tomatoes. */
        const val STRIPPED_PENALTY = 0.97f
    }
}

/** Lower-cases, removes punctuation and cooking adjectives, and singularizes words. */
object TextNormalizer {
    private val DESCRIPTORS = setOf(
        "fresh", "freshly", "chopped", "diced", "sliced", "grated", "large", "small", "medium",
        "ripe", "finely", "roughly", "organic", "dried", "optional", "some", "few", "of", "the",
        "peeled", "crushed", "cold", "warm", "softened", "melted", "beaten", "leaves", "for", "serving",
    )

    fun normalize(text: String, stripDescriptors: Boolean = true): String = text.lowercase()
        .replace(Regex("""[^\p{L}\s]"""), " ")
        .split(Regex("""\s+"""))
        .filter { it.isNotBlank() && !(stripDescriptors && it in DESCRIPTORS) }
        .joinToString(" ") { singular(it) }

    private fun singular(word: String): String = when {
        word.length <= 3 -> word
        word.endsWith("ies") -> word.dropLast(3) + "y"
        word.endsWith("oes") -> word.dropLast(2)
        word.endsWith("ches") || word.endsWith("shes") -> word.dropLast(2)
        word.endsWith("ss") -> word
        word.endsWith("s") -> word.dropLast(1)
        else -> word
    }
}
