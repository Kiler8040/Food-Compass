# Store server integration

This branch prepares server-backed data while leaving demo mode enabled by default. The currently deployed GET /stores/1 returned HTTP 404 during manual testing. Do not enable server mode before the real endpoint works.

## Backend contract
GET https://storeserver.taild62fca.ts.net/stores/1 must return a JSON object matching StoreFileDto.kt (see demo_store.json for shape, not IDs). The main and AI APIs must read the same store/product/pickup point IDs from PostgreSQL. Use actual database identifiers, valid walkable points, zones, connections, product prices/units, batches and beacon records. If a different endpoint already exists, adapt RemoteStoreDataSource accordingly.

POST https://storeserver.taild62fca.ts.net:8443/process-recipe receives {"store_id":1,"recipe":"2 apples"} and returns an array of confirmed product objects (product_id, name, store_id, pickup_point_id, plus optional fields). The current AI API does not return ingredient quantities or alternatives. Verify the actual response before release.

## Activation and test
1. Verify GET /stores/1 from a PC returns the complete real store JSON.
2. Set useServerStore = true in AppContainer.kt.
3. Build and run the app. Verify store loading, search, map and route graph.
4. Process a recipe. Verify returned product IDs and pickup point IDs against store data, then add items and navigate.
5. Verify old demo items remain separate; do not migrate by guessing IDs.
6. Add persistent, validated same-store caching and API authentication/rate limits before production.

The original demo mode remains offline and uses its existing extractor and matcher. Server mode has no demo fallback and uses a separate shopping-list preferences namespace. This avoids mixing unrelated product identifiers. No backend changes are included. The base branch had pre-existing missing beacon calibration references; coordinate with its owner if still present. No Android build has been run here.
