package nl.fontys.foodcompass.ui.recipe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.Product
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.source.AiProduct
import nl.fontys.foodcompass.data.source.instagramRecipeUrl
import nl.fontys.foodcompass.domain.recipe.Ingredient
import nl.fontys.foodcompass.domain.recipe.IngredientExtractor
import nl.fontys.foodcompass.domain.recipe.MatchResult
import nl.fontys.foodcompass.domain.recipe.ProductMatcher
import nl.fontys.foodcompass.domain.recipe.RuleBasedIngredientExtractor

/** One ingredient row the customer reviews before adding it to the list. */
data class IngredientRow(
    val ingredient: Ingredient,
    val candidates: List<Product>,
    val selected: Product?,
    val included: Boolean,
    val kind: Kind,
    val skipped: Boolean = false,
    val candidateScores: Map<Int, Double> = emptyMap(),
) {
    enum class Kind { MATCHED, NEEDS_CHOICE, NOT_FOUND }
}

data class RecipeUiState(
    val recipeName: String = "",
    val text: String = "",
    val isExtracting: Boolean = false,
    val rows: List<IngredientRow>? = null,
    val addedCount: Int? = null,
    val error: String? = null,
    /** Information, not an error, e.g. that the ingredients were matched on the phone. */
    val notice: String? = null,
) {
    val hasPendingChoices: Boolean get() = rows.orEmpty().any { it.kind == IngredientRow.Kind.NEEDS_CHOICE && it.selected == null && !it.skipped }
    val selectedCount: Int get() = rows.orEmpty()
        .filter { it.included }
        .mapNotNull { it.selected?.id }
        .distinct().size
}

class RecipeViewModel(
    container: AppContainer,
    private val store: Store,
) : ViewModel() {
    private val aiApiClient = container.aiApiClient
    private val repository = container.shoppingListRepository
    private val matcher = ProductMatcher(store.products)

    /** Swap this for the AI team's model – nothing else in the app has to change. */
    private val extractor: IngredientExtractor =
        RuleBasedIngredientExtractor(store.products.flatMap { it.keywords + it.name })

    private val _state = MutableStateFlow(RecipeUiState())
    val state: StateFlow<RecipeUiState> = _state.asStateFlow()

    fun setText(text: String) = _state.update {
        if (it.isExtracting) it else it.copy(text = text, rows = null, addedCount = null, error = null, notice = null)
    }
    fun setName(name: String) = _state.update { it.copy(recipeName = name) }

    fun useExample(example: RecipeExample) =
        _state.update { if (it.isExtracting) it else RecipeUiState(recipeName = example.name, text = example.text) }

    /** A share is an explicit import request, not just text to paste into the form. */
    fun importSharedInstagram(url: String): Boolean {
        if (_state.value.isExtracting) return false
        val normalized = instagramRecipeUrl(url) ?: return false
        _state.value = RecipeUiState(text = normalized)
        extract()
        return true
    }

    fun extract() {
        val text = _state.value.text
        if (text.isBlank() || _state.value.isExtracting) return
        if (text.trim().length > 10000) {
            _state.update { it.copy(error = "Recipe must be at most 10000 characters") }
            return
        }
        _state.update { it.copy(isExtracting = true, rows = null, addedCount = null, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val unmapped = mutableListOf<String>()
                var notice: String? = null
                val results = run {
                    try {
                        aiApiClient.processRecipe(text, store.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Reading an Instagram post needs the server; there is nothing to match offline.
                        if (instagramRecipeUrl(text) != null) throw e
                        // Recipe service unreachable: match on the phone so the feature keeps working.
                        Log.w("RecipeViewModel", "Recipe service not reachable, matching on the phone", e)
                        notice = "The online recipe service could not be reached, so the ingredients were matched on this phone."
                        null
                    }
                }
                val rows = if (results != null) {
                    fun resolve(result: AiProduct): Product? {
                        val product = store.productsById[result.productId]
                        if (product == null || result.storeId != store.id ||
                            (result.pickupPointId != null && result.pickupPointId != product.shelfPointId)) {
                            unmapped.add(result.name)
                            return null
                        }
                        return product
                    }
                    results.map { result ->
                        val ingredient = Ingredient(
                            name = result.ingredient, unit = result.unit,
                            rawQuantity = result.quantity,
                        )
                        val confirmed = result.product?.let(::resolve)
                        val candidates = result.candidates.mapNotNull(::resolve).distinctBy { it.id }
                        val scores = result.candidates.mapNotNull { candidate ->
                            candidate.similarity?.let { candidate.productId to it }
                        }.toMap()
                        when {
                            confirmed != null -> IngredientRow(ingredient, listOf(confirmed), confirmed,
                                included = true, kind = IngredientRow.Kind.MATCHED)
                            candidates.isNotEmpty() -> IngredientRow(ingredient, candidates, null,
                                included = false, kind = IngredientRow.Kind.NEEDS_CHOICE, candidateScores = scores)
                            else -> IngredientRow(ingredient, emptyList(), null,
                                included = false, kind = IngredientRow.Kind.NOT_FOUND)
                        }
                    }
                } else {
                    withContext(Dispatchers.Default) {
                        matcher.matchAll(extractor.extract(text)).map(::toRow)
                            .distinctBy { row -> row.selected?.id?.toString() ?: "?" + row.ingredient.name }
                    }
                }
                _state.update {
                    it.copy(
                        isExtracting = false, rows = rows, notice = notice,
                        error = unmapped.takeIf { names -> names.isNotEmpty() }
                            ?.joinToString(prefix = "Store data does not match AI results: "),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("RecipeViewModel", "Recipe processing failed", e)
                val message = if (instagramRecipeUrl(text) != null)
                    "Importing an Instagram recipe needs the online recipe service, which could not be reached. Please try again later."
                else "Could not process recipe. Please try again."
                _state.update { it.copy(isExtracting = false, error = message) }
            }
        }
    }

    fun toggle(index: Int) = updateRow(index) { it.copy(included = !it.included) }

    fun choose(index: Int, product: Product) =
        updateRow(index) { if (product in it.candidates) it.copy(selected = product, included = true, skipped = false) else it }

    fun skipChoice(index: Int) = updateRow(index) { it.copy(selected = null, included = false, skipped = true) }

    fun addSelectedToList() {
        val state = _state.value
        if (state.hasPendingChoices) return
        val chosen = state.rows.orEmpty().filter { it.included && it.selected != null }
        val recipe = state.recipeName.ifBlank { "recipe" }
        // Preserve every selected recipe amount, but do not treat grams or ingredient
        // count as a number of retail packages. The shopper can adjust packages manually.
        val byProduct = chosen.groupBy { it.selected!!.id }
        byProduct.forEach { (productId, rows) ->
            val amounts = rows.mapNotNull { it.ingredient.quantityLabel }
            repository.add(
                productId, quantity = 1, note = "for $recipe",
                recipeAmounts = amounts,
            )
        }
        _state.update { it.copy(addedCount = byProduct.size) }
    }

    private fun updateRow(index: Int, block: (IngredientRow) -> IngredientRow) = _state.update { s ->
        s.copy(rows = s.rows?.mapIndexed { i, row -> if (i == index) block(row) else row })
    }

    private fun toRow(result: MatchResult): IngredientRow = when (result) {
        is MatchResult.Matched -> IngredientRow(
            result.ingredient, listOf(result.product), result.product, included = true, kind = IngredientRow.Kind.MATCHED,
        )
        // Ambiguous ingredients require the customer's confirmation (Analysis document).
        is MatchResult.Ambiguous -> IngredientRow(
            result.ingredient, result.candidates, selected = null, included = false, kind = IngredientRow.Kind.NEEDS_CHOICE,
        )
        is MatchResult.Unmatched -> IngredientRow(
            result.ingredient, emptyList(), selected = null, included = false, kind = IngredientRow.Kind.NOT_FOUND,
        )
    }
}

data class RecipeExample(val name: String, val text: String)

val RecipeExamples = listOf(
    RecipeExample(
        "Spaghetti carbonara",
        """
        Ingredients
        400 g spaghetti
        150 g pancetta
        4 egg yolks
        100 g parmesan, grated
        2 cloves garlic
        Salt and black pepper to taste

        Method
        Cook the pasta. Fry the pancetta, mix with yolks and cheese.
        """.trimIndent(),
    ),
    RecipeExample(
        "Pancakes",
        """
        - 250 g flour
        - 2 eggs
        - 500 ml milk
        - a pinch of salt
        - butter for frying
        - maple syrup and fresh bananas to serve
        """.trimIndent(),
    ),
    RecipeExample(
        "Quick salad (free text)",
        "Make a fresh salad with lettuce, cherry tomatoes, cucumber and mozzarella. " +
            "Finish with olive oil, lemon juice and some basil.",
    ),
)
