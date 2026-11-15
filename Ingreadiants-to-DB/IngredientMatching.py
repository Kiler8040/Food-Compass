import json
from pathlib import Path
from sentence_transformers import SentenceTransformer


class IngredientMatching:

    def normalize(self, text):
        return " ".join(text.casefold().split())

    def load_ai(self):
        if self.model is not None:
            return

        self.model = SentenceTransformer(
            "sentence-transformers/all-MiniLM-L6-v2"
        )

        names = [
            product["ingredient_name"]
            for product in self.products
        ]

        self.product_embeddings = self.model.encode(
            names,
            convert_to_tensor=True,
            normalize_embeddings=True
        )

    def match_ingredient(self, ingredient):
        normalized = self.normalize(ingredient)

        if not normalized or not self.products:
            return {
                "id": None,
                "ingredient_name": ingredient,
                "matches": []
            }

        exact = [
            product for product in self.products
            if self.normalize(product["ingredient_name"]) == normalized
        ]

        if exact:
            return {
                "id": exact[0]["id"],
                "ingredient_name": exact[0]["ingredient_name"],
                "matches": None
            }

        self.load_ai()

        ingredient_embedding = self.model.encode(
            [normalized],
            convert_to_tensor=True,
            normalize_embeddings=True
        )

        scores = self.model.similarity(
            ingredient_embedding,
            self.product_embeddings
        )[0].tolist()

        ranked = sorted(
            range(len(scores)),
            key=lambda i: scores[i],
            reverse=True
        )

        best_index = ranked[0]
        best_score = scores[best_index]

        if best_score > 0.7:
            product = self.products[best_index]

            return {
                "id": product["id"],
                "ingredient_name": product["ingredient_name"],
                "matches": None
            }

        matches = []

        for i in ranked[:3]:
            product = self.products[i]

            matches.append({
                "id": product["id"],
                "ingredient_name": product["ingredient_name"],
                "score": round(scores[i], 4)
            })

        return {
            "id": None,
            "ingredient_name": ingredient,
            "matches": matches
        }

    def match_ingredient_list(self):
        results = []

        for item in self.ingredient_list:
            ingredient = item.get(
                "ingredient",
                item.get("ingredient_name", "")
            )

            result = self.match_ingredient(ingredient)

            results.append({
                "id": item.get("id", result["id"]),
                "ingredient_name": result["ingredient_name"],
                "matches": result["matches"],
                "quantity": item.get("quantity"),
                "unit": item.get("unit")
            })

        return results

    def __init__(self, ingredient_list, DB_file_name="Dummy-DB.json"):
        self.input_file_name = DB_file_name

        project_path = Path(__file__).resolve().parent.parent

        if isinstance(ingredient_list, (str, Path)):
            ingredients_path = Path(ingredient_list)

            if not ingredients_path.is_absolute():
                ingredients_path = project_path / ingredients_path

            self.ingredient_list = json.loads(
                ingredients_path.read_text(encoding="utf-8")
            )
            output_path = ingredients_path

        else:
            self.ingredient_list = ingredient_list
            output_path = project_path / "matched_products.json"

        products_path = Path(__file__).resolve().parent / self.input_file_name

        self.products = json.loads(
            products_path.read_text(encoding="utf-8")
        )

        self.model = None
        self.product_embeddings = None

        self.matched_ingredients = self.match_ingredient_list()

        output_path.write_text(
            json.dumps(
                self.matched_ingredients,
                indent=4,
                ensure_ascii=False
            ),
            encoding="utf-8"
        )
