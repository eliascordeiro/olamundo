-- Pedido de compra ao fornecedor: intencao de compra que pode ser recebida em partes pelas entradas de mercadoria.
CREATE TABLE purchase_orders (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id),
    number BIGINT NOT NULL,
    supplier_id UUID NOT NULL REFERENCES suppliers(id),
    order_date DATE NOT NULL,
    expected_date DATE NOT NULL,
    status VARCHAR(9) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'PARTIAL', 'RECEIVED', 'CANCELLED')),
    total NUMERIC(12, 2) NOT NULL CHECK (total > 0),
    notes VARCHAR(500),
    cancel_reason VARCHAR(500),
    cancelled_by VARCHAR(255),
    cancelled_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK (expected_date >= order_date),
    CHECK ((status = 'CANCELLED' AND cancel_reason IS NOT NULL AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)
        OR (status <> 'CANCELLED' AND cancel_reason IS NULL AND cancelled_by IS NULL AND cancelled_at IS NULL))
);
CREATE UNIQUE INDEX purchase_orders_store_number_uk ON purchase_orders (store_id, number);
CREATE INDEX purchase_orders_store_date_idx ON purchase_orders (store_id, order_date DESC, number DESC);

CREATE TABLE purchase_order_lines (
    order_id UUID NOT NULL REFERENCES purchase_orders(id),
    line_no INTEGER NOT NULL CHECK (line_no >= 1),
    product_id UUID NOT NULL REFERENCES catalog_products(id),
    product_name VARCHAR(120) NOT NULL,
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(12, 2) NOT NULL CHECK (unit_cost > 0),
    line_total NUMERIC(12, 2) NOT NULL CHECK (line_total > 0),
    received_quantity INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (order_id, line_no),
    UNIQUE (order_id, product_id),
    CHECK (received_quantity >= 0 AND received_quantity <= quantity)
);

ALTER TABLE goods_receipts ADD COLUMN purchase_order_id UUID REFERENCES purchase_orders(id);
ALTER TABLE goods_receipt_lines ADD COLUMN order_line_no INTEGER;
CREATE INDEX goods_receipts_order_idx ON goods_receipts (purchase_order_id) WHERE purchase_order_id IS NOT NULL;
