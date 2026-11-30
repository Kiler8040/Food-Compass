# AI v2 integration deployment

Android sends POST /process-recipe with store_id, recipe, input_type ("text" or "instagram"), response_version: 2.
Response is an array of ingredient rows with original ingredient, quantity, unit, product (confirmed or null), and candidates (up to 3). Each product uses the existing store product fields plus similarity (cosine similarity, not calibrated accuracy).
A score strictly above 0.7 is automatically selected; otherwise the shopper must select an alternative or explicitly skip. Empty candidates mean not found. Legacy clients omit response_version and keep the original response.

## StoreServer
The live Flask app is not tracked in this Android repository. From the Ubuntu user, download the new module using the existing AI clone's configured deploy key:

```bash
cd ~/food-compass
source .venv/bin/activate
cp -p app/main.py "app/main.py.bak-$(date +%Y%m%d-%H%M%S)"
git -C ~/food-compass-aiv2 fetch origin food-compass-server-integration
git -C ~/food-compass-aiv2 show FETCH_HEAD:server/recipe_v2.py > app/recipe_v2.py
```

In live app/main.py, add:
```python
from app.recipe_v2 import process_recipe_v2
```
After existing JSON, recipe and store_id validation (and any authentication checks), just before STEP 2, add:
```python
    if data.get("response_version") == 2:
        return process_recipe_v2(recipe, store_id, data.get("input_type"))
```
Keep all legacy code, authentication and routes intact. Verify imports before reloading only the AI Gunicorn master (port 8000, verify PID); keep the store backend untouched. Test locally before distributing the Android build.

Example:
```bash
curl -X POST http://127.0.0.1:8000/process-recipe -H 'Content-Type: application/json' -d '{"store_id":1,"recipe":"300 g meat\n2 apples","input_type":"text","response_version":2}'
```
Instagram: set input_type to instagram and recipe to a public reel/post URL. Instagram may reject server requests; caption extraction is not video/audio analysis. Android receives shared text links, not binary video files; paste a direct post/reel link if Instagram sends an unsupported share format.

## Testing
Check legacy response, v2 confirmed/ambiguous/unmatched rows, explicit skip, quantities, wrong-store IDs, pasted URL, Instagram share with app cold/warm, and Android build. Existing Firebase authorization header is preserved. The threshold is not an accuracy guarantee: incorrect high-scoring matches can still occur.
