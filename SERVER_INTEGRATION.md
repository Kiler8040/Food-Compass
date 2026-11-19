# Store server integration

This branch prepares server-backed data while leaving demo mode enabled by default. The correct store endpoint was identified as GET /api/stores/{id}/data. Verify its response against StoreFileDto before enabling server mode.

## Backend contract
GET https://storeserver.taild62fca.ts.net/api/stores/1/data must return a JSON object matching StoreFileDto.kt (see demo_store.json for shape, not IDs). The main and AI APIs must read the same store/product/pickup point IDs from PostgreSQL. Use actual database identifiers, valid walkable points, zones, connections, product prices/units, batches and beacon records. If a different endpoint already exists, adapt RemoteStoreDataSource accordingly.

POST https://storeserver.taild62fca.ts.net:8443/process-recipe receives {"store_id":1,"recipe":"2 apples"} and returns an array of confirmed product objects (product_id, name, store_id, pickup_point_id, plus optional fields). The AI API also returns nullable quantity and unit strings for each confirmed ingredient. Unmatched ingredients and alternatives are not returned. Multiple ingredients can refer to the same product ID. The app preserves their amounts in recipe rows and groups selected amounts in shopping-list notes; package count is initialized to one per product and can be adjusted manually. Verify the actual response before release.

## Activation and test
1. Verify GET /api/stores/1/data from a PC returns the complete real store JSON.
2. Set useServerStore = true in AppContainer.kt.
3. Build and run the app. Verify store loading, search, map and route graph.
4. Process a recipe. Verify returned product IDs and pickup point IDs against store data, then add items and navigate.
5. Verify old demo items remain separate; do not migrate by guessing IDs.
6. Add persistent, validated same-store caching and API authentication/rate limits before production.

The original demo mode remains offline and uses its existing extractor and matcher. Server mode has no demo fallback and uses a separate shopping-list preferences namespace. This avoids mixing unrelated product identifiers. No backend changes are included. The base branch had pre-existing missing beacon calibration references; coordinate with its owner if still present. No Android build has been run here.
