
import spacy
import os
import json
from pathlib import Path
from functools import lru_cache


@lru_cache(maxsize=1)
def load_ai():
    model_path = Path(
        os.getenv(
            "SPACY_MODEL_PATH",
            str(Path.home() / "FoodCompassModels" / "model-last")
        )
    ).expanduser()

    if not model_path.exists():
        raise FileNotFoundError(
            f"spaCy model not found: {model_path}"
        )

    return spacy.load(model_path)


class RecipeToIngrediants:

    def extract_ingredient_list(self, doc):
        ingredient_list = []
        line_start = 0

        for line in doc.text.splitlines(keepends=True):
            line_end = line_start + len(line)

            entities = [
                ent for ent in doc.ents
                if ent.start_char >= line_start
                and ent.end_char <= line_end
            ]

            quantity = None
            unit = None

            for ent in entities:
                if ent.label_ == "QUANTITY":
                    if quantity is None:
                        quantity = ent.text

                elif ent.label_ == "UNIT":
                    if unit is None:
                        unit = ent.text

                elif ent.label_ == "INGREDIENT":
                    ingredient_list.append({
                        "quantity": quantity,
                        "unit": unit,
                        "ingredient": ent.text
                    })

                    quantity = None
                    unit = None

            line_start = line_end

        return ingredient_list

    def __init__(self, recipe, save_output=False,
                 output_path=None):

        self.recipe = recipe

        self.nlp = load_ai()

        doc = self.nlp(self.recipe)
        self.ingredient_list = self.extract_ingredient_list(doc)

        if save_output:
            if output_path is None:
                output_path = (
                    Path(__file__).resolve().parent.parent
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
