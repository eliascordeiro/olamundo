-- Etapa 10: comissao por loja e grupo, congelada na confirmacao da venda; base dos relatorios.
CREATE TABLE store_group_commissions (
    store_id UUID NOT NULL REFERENCES stores(id),
    group_id UUID NOT NULL REFERENCES product_groups(id),
    commission NUMERIC(5, 2) NOT NULL CHECK (commission BETWEEN 0 AND 100),
    updated_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (store_id, group_id)
);

-- Nulas em vendas anteriores a esta migracao: essas vendas ficam sem comissao calculada.
ALTER TABLE sales_order_lines
    ADD COLUMN commission_rate NUMERIC(5, 2) CHECK (commission_rate BETWEEN 0 AND 100),
    ADD COLUMN commission_amount NUMERIC(12, 2) CHECK (commission_amount >= 0);

CREATE INDEX sales_orders_confirmed_idx ON sales_orders (store_id, confirmed_at) WHERE status = 'CONFIRMED';
