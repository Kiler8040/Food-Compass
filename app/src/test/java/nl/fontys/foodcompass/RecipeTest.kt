package nl.fontys.foodcompass

import nl.fontys.foodcompass.domain.recipe.Ingredient
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.domain.recipe.MatchResult
import nl.fontys.foodcompass.domain.recipe.ProductMatcher
import nl.fontys.foodcompass.domain.recipe.RuleBasedIngredientExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTest {
    @Test
    fun `shopping recipe amounts remain separate from item count`() {
        val item = ShoppingItem(21, quantity = 1, recipeAmounts = listOf("750 g", "1/2 cup"))
        assertEquals("750 g + 1/2 cup", item.recipeAmountLabel)
        assertEquals("750 g + 1/2 cup", item.copy(quantity = 2).recipeAmountLabel)
        assertEquals(null, ShoppingItem(21).recipeAmountLabel)
    }

    private val store = TestData.store
    private val extractor = RuleBasedIngredientExtractor(store.products.flatMap { it.keywords + it.name })
    private val matcher = ProductMatcher(store.products)

    @Test
    fun `ingredient lines are parsed into quantity, unit and name`() {
        val result = extractor.extractSync(
            """
            Ingredients
            400 g spaghetti
            - 2 eggs
            1 1/2 cups flour
            3 cloves garlic, minced
            a pinch of salt
            Salt and black pepper to taste
            Method
            Cook the spaghetti in salted water.
            """.trimIndent(),
        )
        assertEquals(listOf("spaghetti", "eggs", "flour", "garlic", "salt", "black pepper"), result.map { it.name })
        assertEquals(400.0, result[0].quantity!!, 0.0)
        assertEquals("g", result[0].unit)
        assertEquals(1.5, result[2].quantity!!, 0.0)
        assertEquals("cup", result[2].unit)
        assertEquals("clove", result[3].unit)
    }

    @Test
    fun `server ingredient amounts preserve fractions ranges and missing units`() {
        assertEquals("750 g", Ingredient("Pasta", unit = "g", rawQuantity = "750").quantityLabel)
        assertEquals("1/2 cup", Ingredient("Milk", unit = "cup", rawQuantity = "1/2").quantityLabel)
        assertEquals("2-3", Ingredient("Apples", rawQuantity = "2-3").quantityLabel)
        assertEquals("2", Ingredient("Apples", rawQuantity = "2").quantityLabel)
        assertEquals(null, Ingredient("Salt").quantityLabel)
        assertEquals("1.5 cup", Ingredient("Flour", quantity = 1.5, unit = "cup").quantityLabel)
    }

    @Test
    fun `free text is scanned for known products`() {
        val names = extractor.extractSync("Make a salad with lettuce, cherry tomatoes and olive oil.").map { it.name }
        assertTrue("cherry tomato" in names)
        assertTrue("olive oil" in names)
        assertTrue("oil" !in names)
    }

    @Test
    fun `matching handles plurals, typos and ambiguity`() {
        fun match(name: String) = matcher.match(Ingredient(name))

        assertEquals("Tomatoes", (match("ripe tomatoes") as MatchResult.Matched).product.name)
        assertEquals("Eggs", (match("egg yolks") as MatchResult.Matched).product.name)
        assertEquals("Spaghetti", (match("spagetti") as MatchResult.Matched).product.name)
        assertEquals("Bacon", (match("pancetta") as MatchResult.Matched).product.name)
        assertEquals("Tomato passata", (match("chopped tomatoes") as MatchResult.Matched).product.name)
        val pasta = match("pasta") as MatchResult.Ambiguous
        assertEquals(setOf("Spaghetti", "Penne"), pasta.candidates.map { it.name }.toSet())
        assertTrue(match("saffron") is MatchResult.Unmatched)
    }
}
