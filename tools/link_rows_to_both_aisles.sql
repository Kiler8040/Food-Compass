-- Joins every shelf row to the aisle behind it as well as the one in front of it (store 1).
--
-- Today each row's middle pickup point is linked only to the beacon point in front of it
-- (9-3, 14-4, 17-5, 22-6). Going deeper into the store therefore routes back to that beacon
-- first: 9 -> 3 -> 4 -> 14 is 4.1 m, while 9 -> 4 -> 14 is 2.1 m. These four links are the
-- mirror images of the existing ones, with the same 1.04 m distance.
--
-- The app already adds these links itself (AisleWalkways.linkBothAisles), so nothing breaks
-- before or after this runs. Ids 27-30 follow tools/back_row_zone_b5.sql (23-26); if that file
-- has not been run yet, the ids are still free. Everything runs in one transaction.

BEGIN;

INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (27, 1, 9, 4, 1.04),
    (28, 1, 14, 5, 1.04),
    (29, 1, 17, 6, 1.04),
    (30, 1, 22, 7, 1.04);

COMMIT;
