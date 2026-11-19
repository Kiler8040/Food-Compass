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

## Observed backend schema (19 November 2026)
RemoteStoreDto maps the actual snake_case response separately from the demo JSON. Server product and point IDs are retained. Beacons resolve their point through zones.start_point_id. Zone bounds, product units/categories, physical shelf names, map image contents and batch/discount metadata are not supplied; no demo geometry or IDs are substituted. The server exit is mapped to the route planner's existing checkout/end type, not evidence of a checkout counter. The response reports _missing: ["navigation_connection"] and an empty navigation_connections array. The application loads authoritative store data for search and recipes but disables routing until a connected graph is supplied. The connection row schema (connection_id, from_point_id, to_point_id, distance) is proposed and requires a real sample once the backend adds rows. Search zone filters are shown only for zones with known product membership. Zero stock quantities in the response are not enforced as availability by the existing catalogue model. No live Android build or deployment test was performed.

## Recipe quantities without catalogue packaging data
Ingredient quantity and unit come from the AI response. The shopping list persists recipeAmounts separately from the adjustable shopping count, and shows them on recipe-derived entries (including catalogue entries already in the list). Repeated amounts are preserved verbatim, not converted or inferred. Unknown catalogue units are blank and omitted from the UI; no database change or fabricated package size is needed. Older shopping-list entries retain their existing notes and can be re-added from a recipe to populate the new field. Prices and item counts remain independent of recipe amounts; automatic package calculation is not supported.

## Illustrative store map backdrop
The original visuals were drawn by StoreMap.kt from assets/demo_store.json, not from a PNG. The remote classroom demo (store 1, 9 x 12 m, known shelf coordinates, central entrance and exit) now reuses its 16 decorative shelf sections and five colour bands in the map UI only. A central passage and door openings are provided; obsolete shelf labels and the old internal partition are omitted. The backdrop is explicitly labelled illustrative and is not a physical layout verification. It is not copied into the store model, graph, product IDs or BLE zone boundaries. Other stores retain their original rendering. No Android build/device test has been performed for this restoration.

### Current-coordinate decorative map
The backdrop now derives all 16 shelf rectangles from live pickup coordinates instead of the old bundled rows. It displays current pickup-point IDs, current zone names and midpoint bands between the five server zone anchors. A central passage is kept clear; the original demo mode is unchanged. Actual shelf footprints, walls and zone coverage are still not supplied by the backend, so this remains an illustrative rendering. It does not change graph edges, distances, product IDs, BLE positioning or manual zone selection. Android build/device testing is still required.

## Final checkout navigation
After all products are picked or skipped, the app keeps the map and BLE positioning active, replans with no product stops, and shows the final leg to the server checkout/end point. An explicit arrival confirmation is required before the completion summary. Undo returns to product navigation. Store 1 currently uses the server's exit point as its checkout destination; no separate checkout coordinates are available. No changes were made to the route algorithm or server data. Added checkout-state and route tests; not run on an Android build here.
