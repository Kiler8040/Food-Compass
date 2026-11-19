
from flask import Flask, request, jsonify

from app.recipe_extraction import RecipeToIngrediants
from app.ingredient_matching import IngredientMatching
from app.db import get_product_details


app = Flask(__name__)


@app.get("/health")
def health():
    return jsonify({
        "status": "online",
        "service": "Food Compass AI"
    })


@app.post("/process-recipe")
def process_recipe():

    # STEP 1: Receive recipe and store ID
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "error": "Invalid JSON request"
        }), 400

    recipe = data.get("recipe")
    store_id = data.get("store_id")

    if (
        not isinstance(recipe, str)
        or not 1 <= len(recipe.strip()) <= 10000
    ):
        return jsonify({
            "error": "Invalid recipe"
        }), 400

    if type(store_id) is not int or store_id <= 0:
        return jsonify({
            "error": "Valid store_id is required"
        }), 400

    # STEP 2: Extract ingredients using spaCy
    extraction_ai = RecipeToIngrediants(
        recipe,
        save_output=False
    )

    ingredients = extraction_ai.ingredient_list

    # STEP 3: Match ingredients with PostgreSQL products
    matching_ai = IngredientMatching(
        ingredients,
        save_output=False
    )

    matched_ingredients = matching_ai.matched_ingredients

    # STEP 4: Get confirmed product IDs
    product_ids = list(dict.fromkeys(
        item["id"]
        for item in matched_ingredients
        if item.get("id") is not None
    ))

    # STEP 5: Get product locations from PostgreSQL
    product_details = get_product_details(
        product_ids,
        store_id
    )

    # STEP 6: Prepare formatted JSON output
    results = []

    for item in matched_ingredients:
        product_id = item.get("id")

        if product_id is None or product_id not in product_details:
            continue

        results.append({
            **product_details[product_id],
            "quantity": item.get("quantity"),
            "unit": item.get("unit")
        })

    # STEP 7: Return JSON to the phone
    return jsonify(results)


if __name__ == "__main__":
    app.run(
        host="127.0.0.1",
        port=8000,
        debug=False
    )
