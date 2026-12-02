-- Undoes tools/move_beacons_into_aisles.sql for store 1: the beacons go back to the centre
-- walkway (points 3-7). Move the physical beacons back as well. One transaction.

BEGIN;

UPDATE zone SET start_point_id = 3, x = 4.5, y = 10.8 WHERE store_id = 1 AND zone_id = 11;
UPDATE zone SET start_point_id = 4, x = 4.5, y = 8.8 WHERE store_id = 1 AND zone_id = 12;
UPDATE zone SET start_point_id = 5, x = 4.5, y = 6.8 WHERE store_id = 1 AND zone_id = 13;
UPDATE zone SET start_point_id = 6, x = 4.5, y = 4.8 WHERE store_id = 1 AND zone_id = 14;
UPDATE zone SET start_point_id = 7, x = 4.5, y = 2.8 WHERE store_id = 1 AND zone_id = 15;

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

COMMIT;
