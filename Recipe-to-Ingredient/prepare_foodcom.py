import csv
import random
import re
from pathlib import Path

import pandas as pd

DATA = Path("data")
SOURCE = DATA / "recipes.csv"
OUTPUT = DATA / "foodcom_review.csv"

SAMPLE_SIZE = None #50_000
rng = random.Random(42)

# Simple quantities and optional measurement units
NUMBER = r"(?:\d+(?:\.\d+)?(?:\s+\d+/\d+)?|\d+/\d+|[¼½¾⅓⅔])"
UNITS = (
    r"(?:cups?|tsp|tbsp|teaspoons?|tablespoons?|"
    r"grams?|g|kg|ml|liters?|l|ounces?|oz|"
    r"pounds?|lbs?|cloves?)"
)

AMOUNT = re.compile(
    rf"^(?P<quantity>{NUMBER})(?:\s+(?P<unit>{UNITS}))?$",
    re.IGNORECASE
)



def parse_r_list(value):
    if pd.isna(value):
        return []

    value = str(value).strip()

    if value in ("character(0)", "c()", "NA", ""):
        return []

    if value.startswith("c(") and value.endswith(")"):
        contents = value[2:-1]

        # Extract quoted items, including those
        # containing commas or line breaks
        items = re.findall(
            r'"((?:\\.|[^"\\])*)"',
            contents,
            flags=re.DOTALL
        )

        # Clean the extracted strings
        return [
            re.sub(r'\\(["\\])', r'\1', item)
            .replace("\n", " ")
            .replace("\r", " ")
            .strip()
            for item in items
        ]

    return [value]



candidates = []
seen = 0

columns = [
    "RecipeId",
    "RecipeIngredientQuantities",
    "RecipeIngredientParts"
]

for chunk in pd.read_csv(
    SOURCE,
    usecols=columns,
    chunksize=5000,
    dtype=str
):
    for _, recipe in chunk.iterrows():
        quantities = parse_r_list(
            recipe["RecipeIngredientQuantities"]
        )
        ingredients = parse_r_list(
            recipe["RecipeIngredientParts"]
        )

        if len(quantities) != len(ingredients):
            continue

        for quantity, ingredient in zip(
            quantities, ingredients
        ):
            quantity = quantity.strip()
            ingredient = ingredient.strip()

            match = AMOUNT.fullmatch(quantity)

            if not match or not ingredient:
                continue

            # Avoid ingredient strings with embedded
            # amounts requiring extra annotations.
            if any(c.isdigit() for c in ingredient):
                continue

            text = f"{quantity} {ingredient}"

            candidate = {
                "recipe_id": recipe["RecipeId"],
                "text": text,
                "quantity": match.group("quantity"),
                "unit": match.group("unit") or "",
                "ingredient": ingredient,
                "approved": ""
            }

            # Reservoir sampling across the CSV
            seen += 1
            if SAMPLE_SIZE is None:
                candidates.append(candidate)
            elif len(candidates) < SAMPLE_SIZE:
                candidates.append(candidate)
            else:
                index = rng.randrange(seen)
                if index < SAMPLE_SIZE:
                    candidates[index] = candidate

pd.DataFrame(candidates).to_csv(
    OUTPUT, index=False, encoding="utf-8-sig"
)

print("Eligible examples:", seen)
print("Candidates generated:", len(candidates))
print("Saved:", OUTPUT)
