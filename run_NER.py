import torch
import os
import json
import re
from pathlib import Path
from functools import lru_cache

from NER import CharacterWordClassifier as CWC


@lru_cache(maxsize=1)
def load_ai():
    model_path = Path(
        os.getenv(
            "NER_MODEL_PATH",
            str(Path(__file__).resolve().parent / "NER.pt")
        )
    ).expanduser()

    if not model_path.is_file():
        raise FileNotFoundError(f"NER model not found: {model_path}")

    # Load the saved model and its configurations
    checkpoint = torch.load(
        model_path,
        map_location="cpu",
        weights_only=True
    )

    # Recreate the original AI architecture
    model = CWC(
        checkpoint["vocab_size"],
        checkpoint["n_embd"],
        checkpoint["block_size"],
        checkpoint["dropout"]
    )
    # Load the trained parameters
    model.load_state_dict(checkpoint["model_state_dict"])
    # Disable training-specific behaviour
    model.eval()
    return model, checkpoint


class RecipeToIngrediants:

    # Encoder, decoder and tokenization functions
    def encode(self, text): return [self.vocabs.index(char) if char in self.vocabs else 1 for char in text]
    def decode(self, numbers): return ''.join([self.vocabs[num] if 0 <= num < len(self.vocabs) else '�' for num in numbers])
    def tokenize(self, text): return list(re.finditer(self.tokenizer_pattern, text.lower()))

    # Classify each word and combine neighbouring words
    # with the same classification into entities
    # So instead of "peanut" + "butter" -> "peanut butter"
    @torch.inference_mode()
    def extract_entities(self, line):
        # Skip empty lines and comments
        if not line.strip() or line.strip().startswith("#"):
            return []

        normalized = line.lower()
        matches = self.tokenize(line)

        # Check if any tokens were found
        if not matches:
            return []

        # Tokenize and encode each word individually
        tokens = [match.group() for match in matches]
        encoded_tokens = [self.encode(token) for token in tokens]

        max_words = len(tokens)
        max_chars = max(len(token) for token in encoded_tokens)

        # Check the maximum character length of a word
        if max_chars > self.block_size:
            raise ValueError(f"Word length {max_chars} exceeds block size {self.block_size}")

        # Create an input tensor containing one ingredient line
        x = torch.zeros((1, max_words, max_chars), dtype=torch.long)

        # Fill the tensor with the encoded characters
        for i, token in enumerate(encoded_tokens):
            x[0, i, :len(token)] = torch.tensor(token)

        # Get the classification scores
        logits, _ = self.nlp(x)

        # Select the most likely classification for each word
        predictions = logits.argmax(dim=-1)[0].tolist()

        entities = []
        current_entity = None

        # Preserve the original capitalization where offsets match
        source = line if len(line) == len(normalized) else normalized

        # Combine consecutive words with the same classification
        for match, prediction in zip(matches, predictions):
            label = self.ID_TO_TAG[prediction]

            if label == "O":
                current_entity = None
                continue

            if current_entity is not None and current_entity["label"] == label:
                current_entity["end"] = match.end()
                current_entity["text"] = source[
                    current_entity["start"]:current_entity["end"]
                ]

            else:
                current_entity = {
                    "text": source[match.start():match.end()],
                    "label": label,
                    "start": match.start(),
                    "end": match.end()
                }
                entities.append(current_entity)

        return entities

    def extract_ingredient_list(self, recipe):
        ingredient_list = []

        # Process each ingredient line individually
        for line in recipe.splitlines():

            # Skip empty lines and comments
            if not line.strip() or line.strip().startswith("#"):
                continue

            entities = self.extract_entities(line)

            quantity = None
            unit = None
            ingredients = []

            # Collect all classified entities from the line
            for ent in entities:

                if ent["label"] == "QUANTITY":
                    if quantity is None:
                        quantity = ent["text"]

                elif ent["label"] == "UNIT":
                    if unit is None:
                        unit = ent["text"]

                elif ent["label"] == "INGREDIENT":
                    ingredients.append(ent["text"])

            # Combine all classified ingredients into a single string
            if ingredients:
                ingredient_list.append({
                    "quantity": quantity,
                    "unit": unit,
                    "ingredient": " ".join(ingredients)
                })

        return ingredient_list

    def __init__(self, recipe, save_output=False, output_path=None):
        self.recipe = recipe

        # Load the trained AI and its configurations
        self.nlp, config = load_ai()

        self.vocabs = config["vocabs"]
        self.block_size = config["block_size"]
        self.tokenizer_pattern = config["tokenizer_pattern"]
        self.TAGS = config["tags"]

        self.ID_TO_TAG = {
            value: key for key, value in self.TAGS.items()
        }

        self.ingredient_list = self.extract_ingredient_list(
            self.recipe
        )

        if save_output:
            if output_path is None:
                output_path = (
                    Path(__file__).resolve().parent
                    / "ingredients.json"
                )

            output_path = Path(output_path)

            output_path.write_text(
                json.dumps(
                    self.ingredient_list,
                    indent=4,
                    ensure_ascii=False
                ),
                encoding="utf-8"
            )