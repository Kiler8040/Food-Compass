-- Fifth shelf row in the Drinks & Frozen zone (zone 15, formerly "Zone B5") (back of the store, next to the exit) for store 1.
--
-- This zone has a beacon but no shelves. This row holds the categories that have no product in
-- the database yet: Drinks, Fish and Frozen. Same pattern as the other rows: four pickup points
-- 1.5 m apart, 1 m in front of the zone's beacon point (id 7), linked to it at x = 4.8.
-- Frozen food is closest to the exit so it stays cold.
--
-- The app already shows this row (BackRowLayout.kt) with exactly these ids. Once the rows below
-- are in the database, the app uses the database instead and nothing else has to change.
--
-- Table and column names follow GET /api/stores/1/data and "python store_api.py --check".
-- Run --check first and adjust a name here if it differs. Everything runs in one transaction.

BEGIN;

-- Pickup points (y = 1.8 m, numbered right to left like rows 1 and 3)
INSERT INTO navigation_point (point_id, store_id, point_type, x, y) VALUES
    (26, 1, 'shelf', 6.3, 1.8),
    (27, 1, 'shelf', 4.8, 1.8),
    (28, 1, 'shelf', 3.3, 1.8),
    (29, 1, 'shelf', 1.8, 1.8);

-- Walkways: beacon point 7 (4.5, 2.8) -> 27, then along the row
INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (23, 1, 7, 27, 1.04),
    (24, 1, 26, 27, 1.5),
    (25, 1, 27, 28, 1.5),
    (26, 1, 28, 29, 1.5);

-- Products
INSERT INTO product (product_id, name, category) VALUES
    (35, 'Mineral water', 'Drinks'),
    (36, 'Orange juice', 'Drinks'),
    (37, 'Cola', 'Drinks'),
    (38, 'Salmon fillet', 'Fish'),
    (39, 'Frozen pizza', 'Frozen'),
    (40, 'Frozen peas', 'Frozen'),
    (41, 'Vanilla ice cream', 'Frozen'),
    (42, 'Frozen berries', 'Frozen');

-- Where each product lies, with price (EUR) and stock
INSERT INTO product_location (location_id, store_id, product_id, pickup_point_id, price, quantity) VALUES
    (39, 1, 35, 29, 0.69, 10),
    (40, 1, 36, 29, 2.39, 10),
    (41, 1, 37, 29, 1.79, 10),
    (42, 1, 38, 26, 7.49, 10),
    (43, 1, 39, 27, 3.29, 10),
    (44, 1, 40, 27, 1.59, 10),
    (45, 1, 41, 28, 3.99, 10),
    (46, 1, 42, 28, 3.49, 10);

COMMIT;

-- Check: the response must now contain points 26-29 and products 35-42.
--   curl -s https://storeserver.taild62fca.ts.net/api/stores/1/data | head -c 400
