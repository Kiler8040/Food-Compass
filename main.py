from fastapi import FastAPI
from pydantic import BaseModel, Field

from app.recipe_extraction import RecipeToIngrediants
from app.ingredient_matching import IngredientMatching

import uvicorn


app = FastAPI(
    title="Food Compass API",
    description="Recipe extraction and product matching API",
    version="1.0.0"
)


# Format of the incoming request
class RecipeRequest(BaseModel):
    recipe: str = Field(min_length=1, max_length=10000)


# Check whether the server is running
@app.get("/health")
def health():
    return {
        "status": "online",
        "service": "Food Compass AI"
    }


@app.post("/process-recipe")
def process_recipe(request: RecipeRequest):

    # STEP 1: Extract ingredients using spaCy
    extraction_ai = RecipeToIngrediants(
        request.recipe,
        save_output=False
    )

    ingredients = extraction_ai.ingredient_list

    # STEP 2: Match ingredients with PostgreSQL
    matching_ai = IngredientMatching(
        ingredients,
        save_output=False
    )

    # STEP 3: Get the formatted results
    matched_ingredients = matching_ai.matched_ingredients

    # STEP 4: Return JSON to the mobile app
    return matched_ingredients


if __name__ == "__main__":
    uvicorn.run(
        "app.main:app",
        host="127.0.0.1",
        port=8000
    )
