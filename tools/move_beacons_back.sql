-- Undoes tools/move_beacons_into_aisles.sql for store 1: the beacons go back to the centre
-- walkway (points 3-7). Move the physical beacons back as well. One transaction.

BEGIN;

UPDATE store_zone SET start_point_id = 3 WHERE store_id = 1 AND zone_id = 11;
UPDATE store_zone SET start_point_id = 4 WHERE store_id = 1 AND zone_id = 12;
UPDATE store_zone SET start_point_id = 5 WHERE store_id = 1 AND zone_id = 13;
UPDATE store_zone SET start_point_id = 6 WHERE store_id = 1 AND zone_id = 14;
UPDATE store_zone SET start_point_id = 7 WHERE store_id = 1 AND zone_id = 15;

DELETE FROM navigation_connection WHERE store_id = 1 AND connection_id BETWEEN 31 AND 40;
INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (9, 1, 9, 10, 1.5),
    (13, 1, 13, 14, 1.5),
    (17, 1, 17, 18, 1.5),
    (21, 1, 21, 22, 1.5),
    (25, 1, 27, 28, 1.5);

UPDATE navigation_point SET point_type = 'beacon'
    WHERE store_id = 1 AND point_id IN (3, 4, 5, 6, 7);
DELETE FROM navigation_point WHERE store_id = 1 AND point_id BETWEEN 30 AND 34;


-- 5. Every point gets the zone it now lies in
SELECT food_compass_assign_point_zones(1);

COMMIT;
