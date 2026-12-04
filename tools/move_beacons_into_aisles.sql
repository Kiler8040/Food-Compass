-- Moves the five beacons of store 1 from the centre walkway into the shelf rows (aisles).
--
-- Why: today the beacons hang on the centre walkway at y 10.8 / 8.8 / 6.8 / 4.8 / 2.8, and every
-- shelf row (y 9.8 / 7.8 / 5.8 / 3.8) lies exactly halfway between two of them. In a row both
-- neighbouring beacons are about equally strong, so the phone cannot tell which zone the customer
-- is in – exactly where the customer stops to pick products. With one beacon in the middle of
-- each row, every row becomes the centre of its own zone and the zone borders fall on the centre
-- walkway between the rows, where the customer only passes.
--
-- New positions (x 4.05 = middle of the row, at the end of the left shelf facing the centre
-- walkway, about 1 m above the floor):
--     beacon minor 1  Dairy & Breakfast        (4.05, 9.8)   row 1, pickup points 8-11
--     beacon minor 2  Fresh Produce            (4.05, 7.8)   row 2, pickup points 12-15
--     beacon minor 3  Meat & Pantry            (4.05, 5.8)   row 3, pickup points 16-19
--     beacon minor 4  Coffee, Baking & Sweets  (4.05, 3.8)   row 4, pickup points 20-23
--     beacon minor 5  Drinks & Frozen          (4.05, 1.8)   row 5, pickup points 26-29 (back row)
-- The physical beacons must be moved to these spots at the same time; the database and the room
-- must match, otherwise the app puts the customer in the wrong zone.
--
-- Run first (in this order): tools/back_row_zone_b5.sql (row 5, connections 23-26) and
-- tools/link_rows_to_both_aisles.sql (connections 27-30). The old beacon points 3-7 stay on the
-- centre walkway as junctions, so every route keeps working. The beacon-to-zone link (beacon
-- 16-20 -> zone 11-15) does not change; only the zone's start point and anchor move.
-- The apps (Android, iOS, web) work with the data before and after this script.
--
-- Run AFTER server_store_data.sql (it adds row 5 and the walkway links this file needs).
-- The zone's x/y in the API come from its start point, so only start_point_id changes. One transaction.

BEGIN;

-- 1. New beacon points in the middle of each row
INSERT INTO navigation_point (point_id, store_id, point_type, x, y) VALUES
    (30, 1, 'beacon', 4.05, 9.8),
    (31, 1, 'beacon', 4.05, 7.8),
    (32, 1, 'beacon', 4.05, 5.8),
    (33, 1, 'beacon', 4.05, 3.8),
    (34, 1, 'beacon', 4.05, 1.8);

-- 2. The old beacon points on the centre walkway become plain junctions
UPDATE navigation_point SET point_type = 'junction'
    WHERE store_id = 1 AND point_id IN (3, 4, 5, 6, 7);

-- 3. Put each beacon point into its row: the link between the two middle pickup points
--    (9-10, 13-14, 17-18, 21-22, 27-28) is split in two halves of 0.75 m
DELETE FROM navigation_connection WHERE store_id = 1 AND connection_id IN (9, 13, 17, 21, 25);
INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (31, 1, 9, 30, 0.75),
    (32, 1, 30, 10, 0.75),
    (33, 1, 13, 31, 0.75),
    (34, 1, 31, 14, 0.75),
    (35, 1, 17, 32, 0.75),
    (36, 1, 32, 18, 0.75),
    (37, 1, 21, 33, 0.75),
    (38, 1, 33, 22, 0.75),
    (39, 1, 27, 34, 0.75),
    (40, 1, 34, 28, 0.75);

-- 4. Each zone starts at (and is anchored on) its new beacon point
UPDATE store_zone SET start_point_id = 30 WHERE store_id = 1 AND zone_id = 11;
UPDATE store_zone SET start_point_id = 31 WHERE store_id = 1 AND zone_id = 12;
UPDATE store_zone SET start_point_id = 32 WHERE store_id = 1 AND zone_id = 13;
UPDATE store_zone SET start_point_id = 33 WHERE store_id = 1 AND zone_id = 14;
UPDATE store_zone SET start_point_id = 34 WHERE store_id = 1 AND zone_id = 15;


-- 5. Every point gets the zone it now lies in
SELECT food_compass_assign_point_zones(1);

COMMIT;

-- Check: zones must now have start points 30-34, points 3-7 type "junction".
--   curl -s https://storeserver.taild62fca.ts.net/api/stores/1/data | python3 -m json.tool | grep -A6 '"zones"'
-- Undo: tools/move_beacons_back.sql
