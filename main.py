from flask import Flask, request, jsonify

from app.recipe_extraction import RecipeToIngrediants
from app.ingredient_matching import IngredientMatching


app = Flask(__name__)


# Check whether the server is running
@app.get("/health")
def health():
    return jsonify({
        "status": "online",
        "service": "Food Compass AI"
    })


# Receive and process a recipe
@app.post("/process-recipe")
def process_recipe():

    # STEP 1: Get the recipe from the incoming JSON
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "error": "Invalid JSON request"
        }), 400

    recipe = data.get("recipe")

    # Validate the recipe
    if (
        not isinstance(recipe, str)
        or not 1 <= len(recipe.strip()) <= 10000
    ):
        return jsonify({
            "error": "Recipe must contain between 1 and 10000 characters"
        }), 400

    # STEP 2: Extract ingredients using spaCy
    extraction_ai = RecipeToIngrediants(
        recipe,
        save_output=False
    )

    ingredients = extraction_ai.ingredient_list

    # STEP 3: Match ingredients with PostgreSQL
    matching_ai = IngredientMatching(
        ingredients,
        save_output=False
    )

    # STEP 4: Get the formatted results
    matched_ingredients = matching_ai.matched_ingredients

    # STEP 5: Return JSON to the mobile app
    return jsonify(matched_ingredients)


if __name__ == "__main__":
    app.run(
        host="127.0.0.1",
        port=8000,
        debug=False
    )
