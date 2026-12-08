
import torch
import os
import json
from pathlib import Path
from functools import lru_cache

from SNN import SiameseNeuralNetwork as SNN


@lru_cache(maxsize=1)
def load_ai():
    model_path = Path(
        os.getenv(
            "SNN_MODEL_PATH",
            str(Path(__file__).resolve().parent / "SNN.pt")
        )
    ).expanduser()

    if not model_path.is_file():
        raise FileNotFoundError(f"SNN model not found: {model_path}")

    # Load the saved model and its configurations
    checkpoint = torch.load(
        model_path,
        map_location="cpu",
        weights_only=True
    )

    # Recreate the original AI architecture
    model = SNN(
        checkpoint["vocab_size"],
        checkpoint["n_embd"],
        checkpoint["hidden_size"],
        checkpoint["output_size"]
    )

    # Load the trained parameters
    model.load_state_dict(checkpoint["model_state_dict"])

    # Disable training-specific behaviour
    model.eval()
    return model, checkpoint


class IngredientMatching:

    # Encoder, decoder and normalization functions
    def normalize(self, text): return " ".join(text.casefold().split())
    def encode(self, text): return [self.vocabs.index(char) if char in self.vocabs and char != "\0" else self.vocabs.index("�") for char in self.normalize(text)]
    def decode(self, numbers): return ''.join([self.vocabs[num] if 0 < num < len(self.vocabs) else '�' for num in numbers if num != 0])

    # Convert two strings into input tensors
    def create_tensors(self, ingredient, product):

        # Encode both names individually
        encoded_ingredient = self.encode(ingredient)
        encoded_product = self.encode(product)

        # Check that both names contain characters
        if not encoded_ingredient or not encoded_product:
            raise ValueError("Ingredient or product is empty")

        # Find the maximum number of characters
        max_chars = max(
            len(encoded_ingredient),
            len(encoded_product)
        )

        # Check if the names fit within the block size else cut to the limit (aka 32 lenght)
        if max_chars > self.block_size:
            encoded_ingredient = encoded_ingredient[:self.block_size]
            encoded_product = encoded_product[:self.block_size]
            max_chars = self.block_size

        # Create empty tensors with padding
        a = torch.zeros((1, max_chars), dtype=torch.long)
        b = torch.zeros((1, max_chars), dtype=torch.long)

        # Fill the tensors with the encoded characters
        a[0, :len(encoded_ingredient)] = torch.tensor(encoded_ingredient)
        b[0, :len(encoded_product)] = torch.tensor(encoded_product)

        return a, b

    # Compare two strings using the trained SNN
    @torch.inference_mode()
    def compare(self, ingredient, product):

        # Create the input tensors
        a, b = self.create_tensors(
            ingredient,
            product
        )

        # Get the cosine similarity between the two names
        similarity, _ = self.snn(a, b)

        return similarity.item()

    # Find the most similar products
    def match_ingredient(self, ingredient):

        matches = []

        # Check for an exact match before using the AI
        for product in self.products:

            if self.normalize(ingredient) == self.normalize(product["name"]):

                return [{
                    **product,
                    "similarity": 1.0
                }]

        # Compare the ingredient against every product
        for product in self.products:

            similarity = self.compare(
                ingredient,
                product["name"]
            )

            matches.append({
                **product,
                "similarity": similarity
            })

        # Sort the products from highest to lowest similarity
        matches.sort(
            key=lambda match: match["similarity"],
            reverse=True
        )

        # Check if any products were found
        if not matches:
            return []

        # Return the best product if it passes the threshold
        if matches[0]["similarity"] > self.threshold:
            return [matches[0]]

        # Otherwise, return the top matching products
        return matches[:self.top_k]

    # Match all extracted ingredients against the products
    def match_ingredient_list(self, ingredients):

        ingredient_list = []

        # Process each extracted ingredient individually
        for ingredient in ingredients:

            matches = self.match_ingredient(
                ingredient["ingredient"]
            )

            # Return a single product if the threshold is met
            if matches and matches[0]["similarity"] > self.threshold:

                ingredient_list.append({
                    **matches[0],
                    "quantity": ingredient["quantity"],
                    "unit": ingredient["unit"]
                })

            # Otherwise, return alternative products
            else:
                ingredient_list.append({
                    "ingredient": ingredient["ingredient"],
                    "quantity": ingredient["quantity"],
                    "unit": ingredient["unit"],
                    "matches": matches
                })

        return ingredient_list

    def __init__(
        self,
        products,
        threshold=0.7,
        top_k=3,
        output_path=None
    ):

        self.products = products
        self.threshold = threshold
        self.top_k = top_k

        # Set the default input and output file
        if output_path is None:
            output_path = (
                Path(__file__).resolve().parent
                / "ingredients.json"
            )

        output_path = Path(output_path)

        # Check if the ingredients file exists
        if not output_path.is_file():
            raise FileNotFoundError(
                f"Ingredients file not found: {output_path}"
            )

        # Read the ingredients extracted by the NER
        self.ingredients = json.loads(
            output_path.read_text(encoding="utf-8")
        )

        # Load the trained AI and its configurations
        self.snn, config = load_ai()

        self.vocabs = config["vocabs"]
        self.block_size = config["block_size"]

        # Match the ingredients against the available products
        self.ingredient_list = self.match_ingredient_list(
            self.ingredients
        )

        # Overwrite the ingredients file with the matched products
        output_path.write_text(
            json.dumps(
                self.ingredient_list,
                indent=4,
                ensure_ascii=False
            ),
            encoding="utf-8"
        )
