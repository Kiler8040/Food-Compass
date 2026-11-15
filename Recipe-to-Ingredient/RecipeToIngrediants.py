import spacy
from pathlib import Path
import webbrowser
import json

class RecipeToIngrediants:

    def extract_ingredient_list(self, doc):
            ingredient_list = []
            line_start = 0
    
            # Process each line independently
            for line in doc.text.splitlines(keepends=True):
                line_end = line_start + len(line)
    
                # Find entities belonging to this line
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
    
                        # Reset for another ingredient
                        quantity = None
                        unit = None
    
                line_start = line_end
    
            return ingredient_list
    
    def __init__(self, recipe):
        self.recipe = recipe
        model_path = Path.home() / "FoodCompassModels" / "model-last"
        self.nlp = spacy.load(model_path)
        doc = self.nlp(self.recipe)
        self.ingredient_list = self.extract_ingredient_list(doc)
        
        output_path = Path(__file__).resolve().parent.parent / "ingredients.json"
        output_path.write_text(
            json.dumps(self.ingredient_list, indent=4, ensure_ascii=False),
            encoding="utf-8"
        )
        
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

