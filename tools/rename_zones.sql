-- Gives the five zones of store 1 a name that says what the shopper finds there,
-- instead of "Zone B1" to "Zone B5". The apps show the zone name from the database, so after
-- this update the new names appear in search results, the store map and the route directions.
--
-- Each name follows the products the database places in that zone's shelf row:
--   zone 11 (beacon minor 1, row y 9.8): milk, yogurt, rolls, butter, cheese, eggs, bacon, apples
--   zone 12 (beacon minor 2, row y 7.8): bread, bananas, tomatoes, cucumbers, potatoes, onions, carrots, lettuce
--   zone 13 (beacon minor 3, row y 5.8): chicken, beef, pasta, rice, tomato sauce, olive oil, cereal, oats
--   zone 14 (beacon minor 4, row y 3.8): coffee, tea, sugar, flour, salt, pepper, chocolate, cookies
--   zone 15 (beacon minor 5, back row):  drinks, fish and frozen food (tools/back_row_zone_b5.sql)
--
-- Only the names change: zone ids, beacons, points and connections stay the same.
-- The table is store_zone, the first name store_api.py looks for ("python store_api.py --check" lists it).
-- Run as the database owner: sudo -u postgres psql -d foodcompassdb -f rename_zones.sql
-- If --check shows the zones under "zone" or "zones" instead, use that name. Everything runs in one transaction.

BEGIN;

UPDATE store_zone SET name = 'Dairy & Breakfast'        WHERE store_id = 1 AND zone_id = 11;
UPDATE store_zone SET name = 'Fresh Produce'            WHERE store_id = 1 AND zone_id = 12;
UPDATE store_zone SET name = 'Meat & Pantry'            WHERE store_id = 1 AND zone_id = 13;
UPDATE store_zone SET name = 'Coffee, Baking & Sweets'  WHERE store_id = 1 AND zone_id = 14;
UPDATE store_zone SET name = 'Drinks & Frozen'          WHERE store_id = 1 AND zone_id = 15;

COMMIT;

-- Check: the zones must now carry the new names.
--   curl -s https://storeserver.taild62fca.ts.net/api/stores/1/data | python3 -m json.tool | grep -A6 '"zones"'
--
-- Undo:
--   UPDATE store_zone SET name = 'Zone B' || (zone_id - 10) WHERE store_id = 1 AND zone_id BETWEEN 11 AND 15;
