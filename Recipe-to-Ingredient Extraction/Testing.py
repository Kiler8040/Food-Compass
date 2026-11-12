import json
import RecipeToIngrediants

recipe = """
1 1/2 cups (355 ml) warm water (105°F-115°F)
1 package (2 1/4 teaspoons) active dry yeast
3 3/4 cups (490g) bread flour
2 tablespoons extra virgin olive oil (omit if cooking pizza in a wood-fired pizza oven)
2 teaspoons salt
1 teaspoon sugar
"""

obj = RecipeToIngrediants.RecipeToIngrediants(recipe)

"""

### For visualization in a browser ###

colors = {
    "QUANTITY": "#00FFFF",
    "UNIT": "#FFFF00",
    "INGREDIENT": "#00FF00"
}

options = {"colors": colors}

html = spacy.displacy.render(
    doc,
    style="ent",
    options=options,
    jupyter=False,
    page=True
)

output = Path("recipe_visualization.html")
output.write_text(html, encoding="utf-8")

webbrowser.open(output.resolve().as_uri())
"""
