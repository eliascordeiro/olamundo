ALTER TABLE sales_orders ADD COLUMN number bigint;

UPDATE sales_orders o SET number = n.rn
FROM (SELECT store_id, id, row_number() OVER (PARTITION BY store_id ORDER BY created_at, id) AS rn FROM sales_orders) n
WHERE o.store_id = n.store_id AND o.id = n.id;

ALTER TABLE sales_orders ALTER COLUMN number SET NOT NULL;
CREATE UNIQUE INDEX sales_orders_store_number_uk ON sales_orders (store_id, number);
