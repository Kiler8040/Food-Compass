"""Optional v2 response handler for the existing Food Compass Flask API."""
import re
from urllib.parse import urlparse
from flask import jsonify
from instaloader.exceptions import InstaloaderException
from InstagramExtraction import InstagramExtraction
from run_NER import RecipeToIngrediants
from run_SNN import IngredientMatching
from app.db import get_products, get_product_details


def process_recipe_v2(recipe, store_id, input_type):
    recipe = recipe.strip()
    if input_type not in ("text", "instagram"):
        return jsonify({"error": "Invalid input_type"}), 400
    if input_type == "instagram":
        try:
            url = urlparse(recipe)
            if (url.scheme != "https" or url.hostname not in
                    ("instagram.com", "www.instagram.com")
                    or url.username or url.password or url.port is not None
                    or not re.fullmatch(r"/(?:p|reel|tv)/[A-Za-z0-9_-]+/?", url.path)):
                return jsonify({"error": "Invalid Instagram URL"}), 400
            recipe = InstagramExtraction(recipe).caption.strip()
        except ValueError:
            return jsonify({"error": "Invalid Instagram URL"}), 400
        except InstaloaderException:
            return jsonify({"error": "Instagram extraction failed"}), 502
        if not recipe or len(recipe) > 10000:
            return jsonify({"error": "Invalid caption"}), 422

    ingredients = RecipeToIngrediants(recipe, save_output=False).ingredient_list
    if not ingredients:
        return jsonify([])
    db_products = get_products()
    details = get_product_details([p["id"] for p in db_products], store_id) if db_products else {}
    products = [{"id": p["id"], "name": p["ingredient_name"]}
                for p in db_products if p["id"] in details and p.get("ingredient_name")]
    matched = IngredientMatching(products=products, ingredients=ingredients,
                                 threshold=0.7, top_k=3).ingredient_list

    def product_json(item):
        if item.get("id") not in details:
            return None
        return {**details[item["id"]], "similarity": float(item["similarity"])}

    rows = []
    for ingredient, match in zip(ingredients, matched):
        product = product_json(match) if match.get("similarity", -1) > 0.7 else None
        candidates = [p for item in match.get("matches", [])
                      if (p := product_json(item)) is not None]
        rows.append({"ingredient": ingredient["ingredient"],
                     "quantity": ingredient.get("quantity"),
                     "unit": ingredient.get("unit"),
                     "product": product, "candidates": candidates})
    return jsonify(rows)
