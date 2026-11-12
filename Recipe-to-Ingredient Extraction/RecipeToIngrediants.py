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
        Path("ingredients.json").write_text(
            json.dumps(self.ingredient_list, indent=4, ensure_ascii=False),
            encoding="utf-8"
        )
    

