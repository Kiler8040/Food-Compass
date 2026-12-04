-- Food Compass: everything the store database needs so the Android and iPhone apps get ALL store
-- data from the server and keep no store data of their own.
--
-- Run once on StoreServer as the database owner (takes a few seconds, one transaction):
--
--   sudo -u postgres pg_dump --create foodcompassdb > ~/foodcompassdb_before_2026-12-02.sql
--   sudo -u postgres psql -d foodcompassdb -v ON_ERROR_STOP=1 < server_store_data.sql
--
-- If anything fails, the whole file is rolled back and nothing changes. The file can be run again:
-- every step skips what is already there.
--
-- It contains (sections below):
--   1. Zones: thematic names, a short description, colour and the area of each zone on the map
--   2. Back row: shelf row 5 in the Drinks & Frozen zone with 8 products (was tools/back_row_zone_b5.sql)
--   3. Walkways: every shelf row linked to the aisle behind it (was tools/link_rows_to_both_aisles.sql)
--      and walkways along the left and right wall
--   4. Zone of every navigation point
--   5. Products: category, unit and search words; substitutes and "goes well with"
--      (the apps choose the product pictures themselves, from the name and category)
--   6. Map drawing: shelf units and walls
--   7. Stock with expiry dates: batches, automatic discounts, expired-stock table and the daily job
--   8. Zone messages from the app (anonymous, no personal data)
--   9. Read functions for the API: whole store, offers and expired stock as ready JSON
--  10. Permissions for food_user (read) and food_writer (write)
--
-- Table names: store, store_zone, navigation_point, navigation_connection, product,
-- product_location, ble_beacon. Section 0 stops with a clear message if one of them is missing.

\set ON_ERROR_STOP on
SET client_encoding = 'UTF8';
SET client_min_messages = warning;

BEGIN;

-- ------------------------------------------------------------------------------------------------
-- 0. Check that the tables and columns this file relies on exist
-- ------------------------------------------------------------------------------------------------
DO $$
DECLARE
    needed text[] := ARRAY[
        'store.store_id', 'store.name', 'store.storedimension_x', 'store.storedimension_y',
        'store_zone.zone_id', 'store_zone.store_id', 'store_zone.name', 'store_zone.start_point_id',
        'navigation_point.point_id', 'navigation_point.store_id', 'navigation_point.point_type',
        'navigation_point.x', 'navigation_point.y',
        'navigation_connection.connection_id', 'navigation_connection.store_id',
        'navigation_connection.from_point_id', 'navigation_connection.to_point_id', 'navigation_connection.distance',
        'product.product_id', 'product.name', 'product.category',
        'product_location.location_id', 'product_location.product_id', 'product_location.store_id',
        'product_location.pickup_point_id', 'product_location.price', 'product_location.quantity',
        'ble_beacon.beacon_id', 'ble_beacon.store_id', 'ble_beacon.zone_id',
        'ble_beacon.uuid', 'ble_beacon.major', 'ble_beacon.minor'];
    missing text[];
BEGIN
    SELECT array_agg(n) INTO missing
    FROM unnest(needed) AS n
    WHERE NOT EXISTS (
        SELECT 1 FROM information_schema.columns c
        WHERE c.table_schema = 'public'
          AND c.table_name = split_part(n, '.', 1)
          AND c.column_name = split_part(n, '.', 2));
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'Not found in the database: %. Nothing was changed. Send this message to the app team.',
            array_to_string(missing, ', ');
    END IF;
END $$;

-- ------------------------------------------------------------------------------------------------
-- 1. Zones
--    Each zone is named after what the shopper finds there. The area is the rectangle the zone
--    covers on the store map (metres, origin = back left corner, y grows towards the entrance).
--    The apps use it to colour the map and to let the shopper tap the zone they are in.
-- ------------------------------------------------------------------------------------------------
ALTER TABLE store_zone
    ADD COLUMN IF NOT EXISTS description TEXT,
    ADD COLUMN IF NOT EXISTS color       CHAR(7),
    ADD COLUMN IF NOT EXISTS area_x      REAL,
    ADD COLUMN IF NOT EXISTS area_y      REAL,
    ADD COLUMN IF NOT EXISTS area_width  REAL,
    ADD COLUMN IF NOT EXISTS area_height REAL,
    ADD COLUMN IF NOT EXISTS label_x     REAL,
    ADD COLUMN IF NOT EXISTS label_y     REAL;

UPDATE store_zone z SET
    name = v.name, description = v.description, color = v.color,
    area_x = 0, area_y = v.area_y, area_width = 9.0, area_height = v.area_height,
    label_x = 7.95, label_y = v.area_y + v.area_height / 2
FROM (VALUES
    (11, 'Dairy & Breakfast',       'Milk, yogurt, butter, cheese, eggs, rolls, bacon and apples',          '#43A047', 8.8, 3.2),
    (12, 'Fresh Produce',           'Bread, bananas, tomatoes, cucumbers, potatoes, onions, carrots and lettuce', '#FFB300', 6.8, 2.0),
    (13, 'Meat & Pantry',           'Chicken, beef, pasta, rice, tomato sauce, olive oil, cereal and oats',  '#8D6E63', 4.8, 2.0),
    (14, 'Coffee, Baking & Sweets', 'Coffee, tea, sugar, flour, salt, pepper, chocolate and cookies',        '#1E88E5', 2.8, 2.0),
    (15, 'Drinks & Frozen',         'Water, juice, cola, salmon and frozen food, next to the exit',         '#546E7A', 0.0, 2.8)
) AS v(zone_id, name, description, color, area_y, area_height)
WHERE z.store_id = 1 AND z.zone_id = v.zone_id;

-- ------------------------------------------------------------------------------------------------
-- 2. Back row: shelf row 5 in the Drinks & Frozen zone (zone 15), next to the exit.
--    Four pickup points 1.5 m apart, 1 m in front of the zone's beacon point 7, like the other rows.
-- ------------------------------------------------------------------------------------------------
INSERT INTO navigation_point (point_id, store_id, point_type, x, y) VALUES
    (26, 1, 'shelf', 6.3, 1.8),
    (27, 1, 'shelf', 4.8, 1.8),
    (28, 1, 'shelf', 3.3, 1.8),
    (29, 1, 'shelf', 1.8, 1.8)
ON CONFLICT DO NOTHING;

INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (23, 1, 7, 27, 1.04),
    (24, 1, 26, 27, 1.5),
    (25, 1, 27, 28, 1.5),
    (26, 1, 28, 29, 1.5)
ON CONFLICT DO NOTHING;

INSERT INTO product (product_id, name, category) VALUES
    (35, 'Mineral water', 'Drinks'),
    (36, 'Orange juice', 'Drinks'),
    (37, 'Cola', 'Drinks'),
    (38, 'Salmon fillet', 'Fish'),
    (39, 'Frozen pizza', 'Frozen'),
    (40, 'Frozen peas', 'Frozen'),
    (41, 'Vanilla ice cream', 'Frozen'),
    (42, 'Frozen berries', 'Frozen')
ON CONFLICT DO NOTHING;

INSERT INTO product_location (location_id, store_id, product_id, pickup_point_id, price, quantity) VALUES
    (39, 1, 35, 29, 0.69, 10),
    (40, 1, 36, 29, 2.39, 10),
    (41, 1, 37, 29, 1.79, 10),
    (42, 1, 38, 26, 7.49, 10),
    (43, 1, 39, 27, 3.29, 10),
    (44, 1, 40, 27, 1.59, 10),
    (45, 1, 41, 28, 3.99, 10),
    (46, 1, 42, 28, 3.49, 10)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------
-- 3. Walkways
--    a) Today each row's middle pickup point is linked only to the beacon point in front of it, so
--       a route deeper into the store first walks back. These links join it to the aisle behind it.
--    b) Real aisles are open at both ends: a walkway along the left wall (x 0.525) and the right
--       wall (x 8.025) joins the end of every row, the exit side and the entrance side.
-- ------------------------------------------------------------------------------------------------
INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    (27, 1, 9, 4, 1.04),
    (28, 1, 14, 5, 1.04),
    (29, 1, 17, 6, 1.04),
    (30, 1, 22, 7, 1.04)
ON CONFLICT DO NOTHING;

-- Ids 30-34 stay free for tools/move_beacons_into_aisles.sql (optional, see the guide).
INSERT INTO navigation_point (point_id, store_id, point_type, x, y) VALUES
    (35, 1, 'junction', 0.525, 0.3),    -- left walkway, back (exit side)
    (36, 1, 'junction', 0.525, 1.8),    -- left walkway, aisle 5
    (37, 1, 'junction', 0.525, 3.8),    -- left walkway, aisle 4
    (38, 1, 'junction', 0.525, 5.8),    -- left walkway, aisle 3
    (39, 1, 'junction', 0.525, 7.8),    -- left walkway, aisle 2
    (40, 1, 'junction', 0.525, 9.8),    -- left walkway, aisle 1
    (41, 1, 'junction', 0.525, 10.8),   -- left walkway, front (entrance side)
    (42, 1, 'junction', 8.025, 0.3),    -- right walkway, back
    (43, 1, 'junction', 8.025, 1.8),
    (44, 1, 'junction', 8.025, 3.8),
    (45, 1, 'junction', 8.025, 5.8),
    (46, 1, 'junction', 8.025, 7.8),
    (47, 1, 'junction', 8.025, 9.8),
    (48, 1, 'junction', 8.025, 10.8)    -- right walkway, front
ON CONFLICT DO NOTHING;

-- Ids 31-40 stay free for tools/move_beacons_into_aisles.sql.
INSERT INTO navigation_connection (connection_id, store_id, from_point_id, to_point_id, distance) VALUES
    -- left walkway: joins to exit, row ends and the first beacon point
    (41, 1, 35, 25, 3.98), (42, 1, 36, 29, 1.27), (43, 1, 37, 20, 1.27), (44, 1, 38, 19, 1.27),
    (45, 1, 39, 12, 1.27), (46, 1, 40, 11, 1.27), (47, 1, 41, 3, 3.98),
    -- left walkway itself
    (48, 1, 35, 36, 1.5), (49, 1, 36, 37, 2.0), (50, 1, 37, 38, 2.0), (51, 1, 38, 39, 2.0),
    (52, 1, 39, 40, 2.0), (53, 1, 40, 41, 1.0),
    -- right walkway: joins
    (54, 1, 42, 25, 3.53), (55, 1, 43, 26, 1.73), (56, 1, 44, 23, 1.73), (57, 1, 45, 16, 1.73),
    (58, 1, 46, 15, 1.73), (59, 1, 47, 8, 1.73), (60, 1, 48, 3, 3.53),
    -- right walkway itself
    (61, 1, 42, 43, 1.5), (62, 1, 43, 44, 2.0), (63, 1, 44, 45, 2.0), (64, 1, 45, 46, 2.0),
    (65, 1, 46, 47, 2.0), (66, 1, 47, 48, 1.0)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------
-- 4. Zone of every navigation point
--    A zone's own beacon point belongs to that zone; every other point belongs to the zone whose
--    area it lies in. Run SELECT food_compass_assign_point_zones(1); again after moving points.
-- ------------------------------------------------------------------------------------------------
ALTER TABLE navigation_point ADD COLUMN IF NOT EXISTS zone_id INTEGER;

CREATE OR REPLACE FUNCTION food_compass_assign_point_zones(p_store_id INTEGER) RETURNS INTEGER
LANGUAGE plpgsql AS $$
DECLARE
    changed INTEGER;
BEGIN
    UPDATE navigation_point np SET zone_id = z.zone_id
    FROM store_zone z
    WHERE np.store_id = p_store_id AND z.store_id = p_store_id AND z.start_point_id = np.point_id;

    UPDATE navigation_point np SET zone_id = (
        SELECT z.zone_id FROM store_zone z
        WHERE z.store_id = p_store_id AND z.area_height > 0
          AND np.y >= z.area_y AND np.y <= z.area_y + z.area_height
        ORDER BY z.area_y DESC
        LIMIT 1)
    WHERE np.store_id = p_store_id
      AND NOT EXISTS (SELECT 1 FROM store_zone z WHERE z.store_id = p_store_id AND z.start_point_id = np.point_id);

    SELECT count(*) INTO changed FROM navigation_point WHERE store_id = p_store_id AND zone_id IS NOT NULL;
    RETURN changed;
END $$;

SELECT food_compass_assign_point_zones(1);

-- ------------------------------------------------------------------------------------------------
-- 5. Products
--    category  – shown in search and on the deal cards
--    unit      – package size shown under the name ("1 l", "500 g")
--    keywords  – other words a shopper or a recipe may use; used by search and recipe matching
-- ------------------------------------------------------------------------------------------------
ALTER TABLE product
    ADD COLUMN IF NOT EXISTS unit     VARCHAR(30),
    ADD COLUMN IF NOT EXISTS keywords TEXT[] NOT NULL DEFAULT '{}';
-- Product pictures are chosen by the apps; an icon column from an earlier run is removed.
ALTER TABLE product DROP COLUMN IF EXISTS icon;

UPDATE product p SET category = v.category, unit = v.unit, keywords = v.keywords
FROM (VALUES
    ( 1, 'Dairy',           '1 l',     ARRAY['milk', 'whole milk', 'semi skimmed milk']),
    ( 2, 'Bakery',          '800 g',   ARRAY['bread', 'loaf', 'whole wheat bread']),
    ( 5, 'Dairy',           '500 g',   ARRAY['yogurt', 'yoghurt', 'greek yogurt']),
    ( 6, 'Bakery',          '6 pcs',   ARRAY['rolls', 'bread rolls', 'buns']),
    ( 7, 'Dairy',           '250 g',   ARRAY['butter', 'unsalted butter']),
    ( 8, 'Dairy',           '400 g',   ARRAY['cheese', 'grated cheese', 'gouda', 'parmesan', 'mozzarella']),
    ( 9, 'Eggs',            '10 pcs',  ARRAY['egg', 'eggs', 'egg yolk']),
    (10, 'Meat',            '150 g',   ARRAY['bacon', 'pancetta', 'guanciale']),
    (11, 'Fruit',           '1 kg',    ARRAY['apple', 'apples']),
    (12, 'Fruit',           '5 pcs',   ARRAY['banana', 'bananas']),
    (13, 'Vegetables',      '500 g',   ARRAY['tomato', 'tomatoes', 'cherry tomatoes']),
    (14, 'Vegetables',      '1 pc',    ARRAY['cucumber', 'cucumbers']),
    (15, 'Vegetables',      '2 kg',    ARRAY['potato', 'potatoes']),
    (16, 'Vegetables',      '1 kg',    ARRAY['onion', 'onions', 'red onion']),
    (17, 'Vegetables',      '1 kg',    ARRAY['carrot', 'carrots']),
    (18, 'Vegetables',      '1 head',  ARRAY['lettuce', 'salad']),
    (19, 'Meat',            '500 g',   ARRAY['chicken', 'chicken breast', 'chicken fillet']),
    (20, 'Meat',            '500 g',   ARRAY['beef', 'minced beef', 'ground beef', 'mince']),
    (21, 'Pasta & Rice',    '500 g',   ARRAY['pasta', 'spaghetti', 'penne']),
    (22, 'Pasta & Rice',    '1 kg',    ARRAY['rice', 'basmati rice']),
    (23, 'Sauces & Oil',    '500 g',   ARRAY['tomato sauce', 'passata', 'tomato puree', 'canned tomatoes', 'chopped tomatoes']),
    (24, 'Sauces & Oil',    '750 ml',  ARRAY['olive oil', 'oil', 'extra virgin olive oil']),
    (25, 'Breakfast',       '500 g',   ARRAY['cereal', 'cornflakes']),
    (26, 'Breakfast',       '500 g',   ARRAY['oats', 'rolled oats', 'oatmeal']),
    (27, 'Hot drinks',      '500 g',   ARRAY['coffee', 'ground coffee']),
    (28, 'Hot drinks',      '20 bags', ARRAY['tea', 'black tea']),
    (29, 'Baking & Spices', '1 kg',    ARRAY['sugar', 'caster sugar']),
    (30, 'Baking & Spices', '1 kg',    ARRAY['flour', 'plain flour', 'all purpose flour']),
    (31, 'Baking & Spices', '1 kg',    ARRAY['salt', 'sea salt']),
    (32, 'Baking & Spices', '50 g',    ARRAY['pepper', 'black pepper', 'ground pepper']),
    (33, 'Sweets',          '100 g',   ARRAY['chocolate', 'dark chocolate', 'milk chocolate']),
    (34, 'Sweets',          '200 g',   ARRAY['cookies', 'biscuits']),
    (35, 'Drinks',          '1.5 l',   ARRAY['water', 'mineral water']),
    (36, 'Drinks',          '1 l',     ARRAY['orange juice', 'juice']),
    (37, 'Drinks',          '1.5 l',   ARRAY['cola', 'soda']),
    (38, 'Fish',            '250 g',   ARRAY['salmon', 'salmon fillet', 'fish']),
    (39, 'Frozen',          '1 pc',    ARRAY['pizza', 'frozen pizza']),
    (40, 'Frozen',          '750 g',   ARRAY['peas', 'frozen peas']),
    (41, 'Frozen',          '1 l',     ARRAY['ice cream', 'vanilla ice cream']),
    (42, 'Frozen',          '500 g',   ARRAY['berries', 'frozen berries', 'blueberries'])
) AS v(product_id, category, unit, keywords)
WHERE p.product_id = v.product_id;

-- Substitutes: a product that can replace another one. When a product on the list has no offer
-- of its own but its substitute is discounted, the app offers to swap ("Swap").
CREATE TABLE IF NOT EXISTS product_substitute (
    product_id    INTEGER NOT NULL REFERENCES product (product_id),
    substitute_id INTEGER NOT NULL REFERENCES product (product_id),
    PRIMARY KEY (product_id, substitute_id),
    CHECK (product_id <> substitute_id)
);

INSERT INTO product_substitute (product_id, substitute_id)
SELECT a, b FROM (VALUES (2, 6), (21, 22), (19, 20), (11, 12), (27, 28), (33, 34), (25, 26), (14, 18)) AS v(a, b)
UNION ALL
SELECT b, a FROM (VALUES (2, 6), (21, 22), (19, 20), (11, 12), (27, 28), (33, 34), (25, 26), (14, 18)) AS v(a, b)
ON CONFLICT DO NOTHING;

-- "Goes well with": suggestions on the shopping list (pasta -> tomato sauce).
CREATE TABLE IF NOT EXISTS product_pairing (
    product_id    INTEGER NOT NULL REFERENCES product (product_id),
    pairs_with_id INTEGER NOT NULL REFERENCES product (product_id),
    PRIMARY KEY (product_id, pairs_with_id),
    CHECK (product_id <> pairs_with_id)
);

INSERT INTO product_pairing (product_id, pairs_with_id) VALUES
    (21, 23), (21, 8), (2, 7), (25, 1), (26, 1), (27, 1), (27, 29), (28, 29),
    (30, 9), (30, 29), (18, 13), (18, 14), (19, 22), (39, 37)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------
-- 6. Map drawing (display only, never used for routes)
--    shelf_unit: the shelf rectangle next to each pickup point; front = side the shopper takes from
--    store_wall:  outer walls with the gaps for the entrance (front) and the exit (back)
-- ------------------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS shelf_unit (
    shelf_unit_id INTEGER PRIMARY KEY,
    store_id      INTEGER NOT NULL,
    x             REAL    NOT NULL,
    y             REAL    NOT NULL,
    width         REAL    NOT NULL CHECK (width > 0),
    height        REAL    NOT NULL CHECK (height > 0),
    label         VARCHAR(20),
    front         CHAR(1) CHECK (front IN ('N', 'E', 'S', 'W'))
);

INSERT INTO shelf_unit (shelf_unit_id, store_id, x, y, width, height, label, front) VALUES
    ( 1, 1, 5.7, 10.0, 1.2, 0.45,  '8', 'N'), ( 2, 1, 5.0, 10.0, 0.4, 0.45,  '9', 'N'),
    ( 3, 1, 2.7, 10.0, 1.2, 0.45, '10', 'N'), ( 4, 1, 1.2, 10.0, 1.2, 0.45, '11', 'N'),
    ( 5, 1, 1.2,  8.0, 1.2, 0.45, '12', 'N'), ( 6, 1, 2.7,  8.0, 1.2, 0.45, '13', 'N'),
    ( 7, 1, 5.0,  8.0, 0.4, 0.45, '14', 'N'), ( 8, 1, 5.7,  8.0, 1.2, 0.45, '15', 'N'),
    ( 9, 1, 5.7,  6.0, 1.2, 0.45, '16', 'N'), (10, 1, 5.0,  6.0, 0.4, 0.45, '17', 'N'),
    (11, 1, 2.7,  6.0, 1.2, 0.45, '18', 'N'), (12, 1, 1.2,  6.0, 1.2, 0.45, '19', 'N'),
    (13, 1, 1.2,  4.0, 1.2, 0.45, '20', 'N'), (14, 1, 2.7,  4.0, 1.2, 0.45, '21', 'N'),
    (15, 1, 5.0,  4.0, 0.4, 0.45, '22', 'N'), (16, 1, 5.7,  4.0, 1.2, 0.45, '23', 'N'),
    (17, 1, 5.7,  2.0, 1.2, 0.45, '26', 'N'), (18, 1, 5.0,  2.0, 0.4, 0.45, '27', 'N'),
    (19, 1, 2.7,  2.0, 1.2, 0.45, '28', 'N'), (20, 1, 1.2,  2.0, 1.2, 0.45, '29', 'N')
ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS store_wall (
    wall_id  INTEGER PRIMARY KEY,
    store_id INTEGER NOT NULL,
    x1 REAL NOT NULL, y1 REAL NOT NULL,
    x2 REAL NOT NULL, y2 REAL NOT NULL
);

INSERT INTO store_wall (wall_id, store_id, x1, y1, x2, y2) VALUES
    (1, 1, 0.0,  0.0, 4.0,  0.0),    -- back wall, left of the exit
    (2, 1, 5.0,  0.0, 9.0,  0.0),    -- back wall, right of the exit
    (3, 1, 0.0, 12.0, 4.0, 12.0),    -- front wall, left of the entrance
    (4, 1, 5.0, 12.0, 9.0, 12.0),    -- front wall, right of the entrance
    (5, 1, 0.0,  0.0, 0.0, 12.0),    -- left wall
    (6, 1, 9.0,  0.0, 9.0, 12.0)     -- right wall
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------
-- 7. Stock with expiry dates
--
--    stock_batch     one delivery of a product: quantity + expiry date (same table as
--                    FoodCompassApp/backend/migrations/001_stock.sql; created here if it is missing).
--                    discount_percent is a discount set by staff by hand; 0 = none.
--    discount_rule   automatic discount by days left until the expiry date.
--    active_stock    every batch that can still be sold, with regular price, discount, discounted
--                    price and days left. Expired batches never appear here, even before the
--                    daily job has run.
--    store_offer     the discounted batches, sorted: soonest expiry first, then highest discount.
--    expired_stock   batches that passed their expiry date, moved there by the daily job, with the
--                    value that was lost.
--
--    Discount = the higher of the staff discount and the rule for the days left.
-- ------------------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS stock_batch (
    batch_id         SERIAL PRIMARY KEY,
    store_id         INTEGER     NOT NULL,
    product_id       INTEGER     NOT NULL REFERENCES product (product_id),
    quantity         INTEGER     NOT NULL CHECK (quantity >= 0),
    expiry_date      DATE,
    discount_percent SMALLINT    NOT NULL DEFAULT 0 CHECK (discount_percent BETWEEN 0 AND 90),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Set when the daily job moves the batch to expired_stock; the row stays for the stock history.
ALTER TABLE stock_batch ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS stock_batch_active_idx
    ON stock_batch (store_id, expiry_date) WHERE archived_at IS NULL;

CREATE TABLE IF NOT EXISTS discount_rule (
    store_id         INTEGER  NOT NULL,
    days_left        SMALLINT NOT NULL CHECK (days_left >= 0),
    discount_percent SMALLINT NOT NULL CHECK (discount_percent BETWEEN 1 AND 90),
    PRIMARY KEY (store_id, days_left)
);

-- 0 days left = expires today. Change the percentages here; the apps follow automatically.
INSERT INTO discount_rule (store_id, days_left, discount_percent) VALUES
    (1, 0, 50),
    (1, 1, 35),
    (1, 2, 30),
    (1, 3, 20)
ON CONFLICT DO NOTHING;

CREATE OR REPLACE VIEW active_stock AS
SELECT b.batch_id,
       b.store_id,
       b.product_id,
       p.name                                   AS product_name,
       b.quantity,
       b.expiry_date,
       (b.expiry_date - CURRENT_DATE)           AS days_left,
       pl.price::NUMERIC(8, 2)                  AS regular_price,
       d.discount_percent,
       round(pl.price::NUMERIC * (100 - d.discount_percent) / 100, 2)::NUMERIC(8, 2) AS discounted_price
FROM stock_batch b
JOIN product p           ON p.product_id = b.product_id
JOIN product_location pl ON pl.product_id = b.product_id AND pl.store_id = b.store_id
CROSS JOIN LATERAL (
    SELECT GREATEST(b.discount_percent, COALESCE((
        SELECT r.discount_percent FROM discount_rule r
        WHERE r.store_id = b.store_id AND r.days_left >= (b.expiry_date - CURRENT_DATE)
        ORDER BY r.days_left
        LIMIT 1), 0))::SMALLINT AS discount_percent
) d
WHERE b.archived_at IS NULL
  AND b.quantity > 0
  AND (b.expiry_date IS NULL OR b.expiry_date >= CURRENT_DATE);

CREATE OR REPLACE VIEW store_offer AS
SELECT * FROM active_stock
WHERE discount_percent > 0
ORDER BY store_id, days_left, discount_percent DESC, product_name;

CREATE TABLE IF NOT EXISTS expired_stock (
    expired_id    BIGSERIAL PRIMARY KEY,
    batch_id      INTEGER       NOT NULL UNIQUE REFERENCES stock_batch (batch_id),
    store_id      INTEGER       NOT NULL,
    product_id    INTEGER       NOT NULL REFERENCES product (product_id),
    product_name  VARCHAR(100)  NOT NULL,
    quantity      INTEGER       NOT NULL,
    expiry_date   DATE          NOT NULL,
    regular_price NUMERIC(8, 2),
    lost_value    NUMERIC(10, 2),
    moved_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS expired_stock_store_idx ON expired_stock (store_id, expiry_date DESC);

-- Moves every batch whose expiry date has passed: copies it to expired_stock (only when there was
-- still stock left) and marks it archived. Returns how many batches were moved.
CREATE OR REPLACE FUNCTION food_compass_move_expired_stock() RETURNS INTEGER
LANGUAGE plpgsql AS $$
DECLARE
    moved INTEGER;
BEGIN
    WITH expired AS (
        UPDATE stock_batch b SET archived_at = now()
        WHERE b.archived_at IS NULL AND b.expiry_date < CURRENT_DATE
        RETURNING b.batch_id, b.store_id, b.product_id, b.quantity, b.expiry_date
    ), copied AS (
        INSERT INTO expired_stock (batch_id, store_id, product_id, product_name, quantity, expiry_date,
                                   regular_price, lost_value)
        SELECT e.batch_id, e.store_id, e.product_id, p.name, e.quantity, e.expiry_date,
               pl.price, round(pl.price::NUMERIC * e.quantity, 2)
        FROM expired e
        JOIN product p ON p.product_id = e.product_id
        LEFT JOIN product_location pl ON pl.product_id = e.product_id AND pl.store_id = e.store_id
        WHERE e.quantity > 0
        ON CONFLICT (batch_id) DO NOTHING
        RETURNING 1
    )
    SELECT count(*) INTO moved FROM expired;
    RETURN moved;
END $$;

-- ------------------------------------------------------------------------------------------------
-- 8. Zone messages from the app
--    While the route screen is open the app sends: store, zone, status and the phone's time, plus
--    a random trip id that is new for every shopping trip. No account, name or device id, so the
--    store can see how busy each zone is without knowing who is there. Kept for 30 days.
-- ------------------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS zone_event (
    event_id    BIGSERIAL PRIMARY KEY,
    store_id    INTEGER     NOT NULL,
    zone_id     INTEGER,
    status      VARCHAR(12) NOT NULL CHECK (status IN ('CONFIRMED', 'UNCERTAIN', 'NO_SIGNAL', 'MANUAL', 'UNAVAILABLE')),
    trip_id     UUID,
    phone_time  TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS zone_event_recent_idx ON zone_event (store_id, received_at DESC);

-- Shoppers per zone in the last 5 minutes (each trip counted once, in its latest zone).
CREATE OR REPLACE VIEW zone_activity AS
SELECT z.store_id, z.zone_id, z.name, count(latest.trip_id) AS shoppers_now
FROM store_zone z
LEFT JOIN (
    SELECT DISTINCT ON (trip_id) trip_id, store_id, zone_id
    FROM zone_event
    WHERE received_at > now() - INTERVAL '5 minutes' AND trip_id IS NOT NULL AND zone_id IS NOT NULL
    ORDER BY trip_id, received_at DESC
) latest ON latest.store_id = z.store_id AND latest.zone_id = z.zone_id
GROUP BY z.store_id, z.zone_id, z.name;

-- The daily job (crontab, see the guide): expired stock out, old zone messages away.
CREATE OR REPLACE FUNCTION food_compass_daily() RETURNS TEXT
LANGUAGE plpgsql AS $$
DECLARE
    moved   INTEGER;
    removed INTEGER;
BEGIN
    moved := food_compass_move_expired_stock();
    DELETE FROM zone_event WHERE received_at < now() - INTERVAL '30 days';
    GET DIAGNOSTICS removed = ROW_COUNT;
    RETURN format('%s expired batch(es) moved, %s old zone message(s) removed', moved, removed);
END $$;

-- ------------------------------------------------------------------------------------------------
-- 9. Read functions for the API: each returns the finished JSON, so an endpoint only runs
--      SELECT food_compass_store_data(1);
--    and sends the result. Field names of the existing response stay the same; new fields are added.
-- ------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION food_compass_store_data(p_store_id INTEGER) RETURNS JSONB
LANGUAGE sql STABLE AS $$
SELECT CASE WHEN s.store_id IS NULL THEN NULL ELSE jsonb_build_object(
    'store', jsonb_build_object(
        'store_id', s.store_id, 'name', s.name,
        'storedimension_x', s.storedimension_x, 'storedimension_y', s.storedimension_y),
    'zones', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'zone_id', z.zone_id, 'store_id', z.store_id, 'name', z.name, 'description', z.description,
            'start_point_id', z.start_point_id, 'x', sp.x, 'y', sp.y, 'color', z.color,
            'area_x', z.area_x, 'area_y', z.area_y, 'area_width', z.area_width, 'area_height', z.area_height,
            'label_x', z.label_x, 'label_y', z.label_y) ORDER BY z.zone_id)
        FROM store_zone z JOIN navigation_point sp ON sp.point_id = z.start_point_id
        WHERE z.store_id = p_store_id), '[]'),
    'beacons', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'beacon_id', b.beacon_id, 'store_id', b.store_id, 'zone_id', b.zone_id, 'zone_name', z.name,
            'uuid', b.uuid, 'major', b.major, 'minor', b.minor) ORDER BY b.beacon_id)
        FROM ble_beacon b LEFT JOIN store_zone z ON z.zone_id = b.zone_id
        WHERE b.store_id = p_store_id), '[]'),
    'navigation_points', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'point_id', np.point_id, 'store_id', np.store_id, 'point_type', np.point_type,
            'x', np.x, 'y', np.y, 'zone_id', np.zone_id) ORDER BY np.point_id)
        FROM navigation_point np WHERE np.store_id = p_store_id), '[]'),
    'navigation_connections', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'connection_id', c.connection_id, 'store_id', c.store_id,
            'from_point_id', c.from_point_id, 'to_point_id', c.to_point_id, 'distance', c.distance)
            ORDER BY c.connection_id)
        FROM navigation_connection c WHERE c.store_id = p_store_id), '[]'),
    'products', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'product_id', p.product_id, 'store_id', pl.store_id, 'location_id', pl.location_id,
            'name', p.name, 'category', p.category, 'unit', p.unit, 'keywords', p.keywords,
            'price', pl.price, 'quantity', COALESCE(st.quantity, pl.quantity, 0),
            'pickup_point_id', pl.pickup_point_id, 'x', pp.x, 'y', pp.y, 'zone_id', pp.zone_id,
            'substitutes', COALESCE((SELECT jsonb_agg(ps.substitute_id ORDER BY ps.substitute_id)
                                     FROM product_substitute ps WHERE ps.product_id = p.product_id), '[]'),
            'pairs_with', COALESCE((SELECT jsonb_agg(pp2.pairs_with_id ORDER BY pp2.pairs_with_id)
                                    FROM product_pairing pp2 WHERE pp2.product_id = p.product_id), '[]'))
            ORDER BY p.product_id)
        FROM product_location pl
        JOIN product p ON p.product_id = pl.product_id
        JOIN navigation_point pp ON pp.point_id = pl.pickup_point_id
        LEFT JOIN (SELECT product_id, sum(quantity) AS quantity FROM active_stock
                   WHERE store_id = p_store_id GROUP BY product_id) st ON st.product_id = p.product_id
        WHERE pl.store_id = p_store_id), '[]'),
    'batches', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'batch_id', a.batch_id, 'product_id', a.product_id, 'expiry_date', a.expiry_date,
            'days_left', a.days_left, 'quantity', a.quantity, 'discount_percent', a.discount_percent,
            'regular_price', a.regular_price, 'discounted_price', a.discounted_price)
            ORDER BY a.days_left, a.discount_percent DESC, a.product_name)
        FROM active_stock a
        WHERE a.store_id = p_store_id AND a.expiry_date IS NOT NULL), '[]'),
    'shelf_units', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'shelf_unit_id', su.shelf_unit_id, 'x', su.x, 'y', su.y, 'width', su.width,
            'height', su.height, 'label', su.label, 'front', su.front) ORDER BY su.shelf_unit_id)
        FROM shelf_unit su WHERE su.store_id = p_store_id), '[]'),
    'walls', COALESCE((
        SELECT jsonb_agg(jsonb_build_object('x1', w.x1, 'y1', w.y1, 'x2', w.x2, 'y2', w.y2) ORDER BY w.wall_id)
        FROM store_wall w WHERE w.store_id = p_store_id), '[]'),
    '_missing', '[]'::jsonb)
END
FROM (SELECT p_store_id AS wanted) w
LEFT JOIN store s ON s.store_id = w.wanted;
$$;

-- Offers in the order the app shows them (soonest expiry first, then highest discount).
CREATE OR REPLACE FUNCTION food_compass_offers(p_store_id INTEGER) RETURNS JSONB
LANGUAGE sql STABLE AS $$
SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'batch_id', o.batch_id, 'product_id', o.product_id, 'name', o.product_name,
    'expiry_date', o.expiry_date, 'days_left', o.days_left, 'quantity', o.quantity,
    'discount_percent', o.discount_percent, 'regular_price', o.regular_price,
    'discounted_price', o.discounted_price)
    ORDER BY o.days_left, o.discount_percent DESC, o.product_name), '[]')
FROM store_offer o WHERE o.store_id = p_store_id;
$$;

-- Expired stock of the last p_days days, newest first (for store staff, not for shoppers).
CREATE OR REPLACE FUNCTION food_compass_expired(p_store_id INTEGER, p_days INTEGER DEFAULT 30) RETURNS JSONB
LANGUAGE sql STABLE AS $$
SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'batch_id', e.batch_id, 'product_id', e.product_id, 'name', e.product_name,
    'quantity', e.quantity, 'expiry_date', e.expiry_date, 'regular_price', e.regular_price,
    'lost_value', e.lost_value, 'moved_at', e.moved_at)
    ORDER BY e.expiry_date DESC, e.product_name), '[]')
FROM expired_stock e
WHERE e.store_id = p_store_id AND e.expiry_date >= CURRENT_DATE - p_days;
$$;

-- ------------------------------------------------------------------------------------------------
-- 10. Ids, time zone and permissions
-- ------------------------------------------------------------------------------------------------
-- Rows above were inserted with fixed ids: move any id counters past them.
DO $$
DECLARE
    t RECORD;
    seq TEXT;
BEGIN
    FOR t IN SELECT * FROM (VALUES ('navigation_point', 'point_id'), ('navigation_connection', 'connection_id'),
                                   ('product', 'product_id'), ('product_location', 'location_id')) AS v(tbl, col)
    LOOP
        seq := pg_get_serial_sequence(t.tbl, t.col);
        IF seq IS NOT NULL THEN
            EXECUTE format('SELECT setval(%L, (SELECT max(%I) FROM %I))', seq, t.col, t.tbl);
        END IF;
    END LOOP;
END $$;

-- "Expires today" must follow the Dutch calendar day, not UTC.
DO $$ BEGIN
    EXECUTE format('ALTER DATABASE %I SET timezone TO %L', current_database(), 'Europe/Amsterdam');
END $$;

-- food_writer is the role for the endpoints that write (zone messages). It is created here when
-- migrations/001_stock.sql has not created it; set its password afterwards with
--   sudo -u postgres psql -d foodcompassdb -c '\password food_writer'
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'food_writer') THEN
        CREATE ROLE food_writer LOGIN;
    END IF;
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO food_writer', current_database());
    GRANT USAGE ON SCHEMA public TO food_writer;
END $$;

DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'food_user') THEN
        GRANT SELECT ON store_zone, navigation_point, product, product_substitute, product_pairing,
                        shelf_unit, store_wall, stock_batch, discount_rule, expired_stock, zone_event,
                        active_stock, store_offer, zone_activity TO food_user;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'food_writer') THEN
        GRANT SELECT ON store_zone, active_stock, store_offer, discount_rule, expired_stock TO food_writer;
        GRANT SELECT, INSERT ON zone_event TO food_writer;
        GRANT USAGE ON SEQUENCE zone_event_event_id_seq TO food_writer;
    END IF;
END $$;

COMMIT;

-- Summary: what the store looks like now.
SELECT (SELECT count(*) FROM store_zone WHERE store_id = 1)                            AS zones,
       (SELECT count(*) FROM navigation_point WHERE store_id = 1)                      AS points,
       (SELECT count(*) FROM navigation_connection WHERE store_id = 1)                 AS connections,
       (SELECT count(*) FROM product_location WHERE store_id = 1)                      AS products,
       (SELECT count(*) FROM product WHERE category IS NULL OR unit IS NULL)           AS products_without_details,
       (SELECT count(*) FROM active_stock WHERE store_id = 1)                          AS active_batches;
