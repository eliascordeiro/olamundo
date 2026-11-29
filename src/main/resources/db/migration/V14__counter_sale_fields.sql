-- Etapa 7: venda de balcao sobre o pedido (cliente, vendedor, frete, desconto por item e custo congelado).
ALTER TABLE sales_orders
    ADD COLUMN customer_id UUID REFERENCES customers(id),
    ADD COLUMN salesperson_id UUID,
    ADD COLUMN freight NUMERIC(12, 2) NOT NULL DEFAULT 0 CHECK (freight >= 0),
    ADD CONSTRAINT sales_orders_salesperson_fk FOREIGN KEY (store_id, salesperson_id)
        REFERENCES salespeople(store_id, id),
    ADD CONSTRAINT sales_orders_total_covers_freight CHECK (total >= freight);

CREATE INDEX sales_orders_customer_idx ON sales_orders (customer_id) WHERE customer_id IS NOT NULL;

-- O nome da regra antiga (line_total = unit_price * quantity) e gerado pelo PostgreSQL; remove pela definicao.
DO $$
DECLARE old_check text;
BEGIN
    FOR old_check IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = 'sales_order_lines'::regclass AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%line_total%unit_price%quantity%'
    LOOP
        EXECUTE format('ALTER TABLE sales_order_lines DROP CONSTRAINT %I', old_check);
    END LOOP;
END $$;

ALTER TABLE sales_order_lines
    ADD COLUMN discount NUMERIC(24, 2) NOT NULL DEFAULT 0 CHECK (discount >= 0),
    ADD COLUMN unit_cost NUMERIC(12, 2) CHECK (unit_cost >= 0),
    ADD CONSTRAINT sales_order_lines_total_check CHECK (line_total = unit_price * quantity - discount AND line_total >= 0);
