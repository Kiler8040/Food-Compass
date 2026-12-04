-- Food Compass: demo stock for store 1, with expiry dates counted from today.
--
-- Run after server_store_data.sql, and again before every demo to get fresh dates:
--
--   sudo -u postgres psql -d foodcompassdb -v ON_ERROR_STOP=1 < demo_stock_batches.sql
--
-- What it does (one transaction):
--   1. Closes the batches of store 1 that are still open (they stay in stock_batch as history).
--   2. Adds one normal delivery of 10 for every product; the shelf life depends on the category.
--   3. Adds the nine discounted products that the apps show today as "sample offers", with the
--      same discount and quantity, so the apps show the same offers, now coming from the database.
--      The discount comes from discount_rule (today -50 %, tomorrow -35 %, in 2 days -30 %,
--      in 3 days -20 %); where the apps use another percentage, it is set on the batch
--      (stock_batch.discount_percent). The higher of the two counts.
--   4. Adds one delivery that expired yesterday and runs the daily job once, so expired_stock
--      shows how expired products are moved out of the shop.

\set ON_ERROR_STOP on

BEGIN;

UPDATE stock_batch SET archived_at = now()
WHERE store_id = 1 AND archived_at IS NULL;

-- 2. Normal deliveries
INSERT INTO stock_batch (store_id, product_id, quantity, expiry_date)
SELECT 1, p.product_id, 10,
       CURRENT_DATE + CASE p.category
           WHEN 'Bakery'     THEN 4
           WHEN 'Meat'       THEN 6
           WHEN 'Fish'       THEN 5
           WHEN 'Dairy'      THEN 12
           WHEN 'Eggs'       THEN 21
           WHEN 'Fruit'      THEN 8
           WHEN 'Vegetables' THEN 8
           WHEN 'Frozen'     THEN 180
           ELSE 365
       END
FROM product p
JOIN product_location pl ON pl.product_id = p.product_id AND pl.store_id = 1;

-- 3. Discounted products (the same nine offers as in the apps)
--    days_left: days until the expiry date (0 = expires today).
--    discount:  set on the batch; 0 = only the discount_rule for the days left.
--    Result:    Bread, Rolls -50 % today; Bananas -40 %, Lettuce -35 %, Milk -35 % tomorrow;
--               Chicken -30 %, Yogurt -30 % in 2 days; Salmon fillet -25 %, Cheese -20 % in 3 days.
INSERT INTO stock_batch (store_id, product_id, quantity, expiry_date, discount_percent)
SELECT 1, p.product_id, v.quantity, CURRENT_DATE + v.days_left, v.discount
FROM (VALUES
    ('Bread',         4, 0,  0),
    ('Rolls',         6, 0,  0),
    ('Milk',          6, 1,  0),
    ('Bananas',       5, 1, 40),
    ('Lettuce',       3, 1,  0),
    ('Chicken',       4, 2,  0),
    ('Yogurt',        5, 2,  0),
    ('Salmon fillet', 3, 3, 25),
    ('Cheese',        4, 3,  0)
) AS v(name, quantity, days_left, discount)
JOIN product p ON p.name = v.name
JOIN product_location pl ON pl.product_id = p.product_id AND pl.store_id = 1;

-- Stop if a product name was not found, instead of silently showing fewer offers.
DO $$
BEGIN
    IF (SELECT count(*) FROM store_offer WHERE store_id = 1) <> 9 THEN
        RAISE EXCEPTION 'Expected 9 offers, found %. Is server_store_data.sql run (Salmon fillet)?',
            (SELECT count(*) FROM store_offer WHERE store_id = 1);
    END IF;
END $$;

-- 4. Expired yesterday: the daily job moves it to expired_stock
--    (only once per day, so running this file twice does not count the same loss twice)
INSERT INTO stock_batch (store_id, product_id, quantity, expiry_date)
SELECT 1, p.product_id, 3, CURRENT_DATE - 1
FROM product p
JOIN product_location pl ON pl.product_id = p.product_id AND pl.store_id = 1
WHERE p.name = 'Lettuce'
  AND NOT EXISTS (SELECT 1 FROM expired_stock e
                  WHERE e.store_id = 1 AND e.product_id = p.product_id
                    AND e.expiry_date = CURRENT_DATE - 1);

SELECT food_compass_daily() AS daily_job;

COMMIT;

-- The offers the apps will show, in their order.
SELECT product_name, quantity, expiry_date, days_left, regular_price, discount_percent, discounted_price
FROM store_offer
WHERE store_id = 1;

SELECT product_name, quantity, expiry_date, lost_value FROM expired_stock WHERE store_id = 1;
