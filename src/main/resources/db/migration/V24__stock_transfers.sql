-- Transferencia de estoque entre lojas da mesma empresa: sai da loja de origem e entra na de destino numa so operacao.
CREATE TABLE stock_transfers (
    id UUID PRIMARY KEY,
    number BIGINT NOT NULL,
    from_store_id UUID NOT NULL REFERENCES stores(id),
    to_store_id UUID NOT NULL REFERENCES stores(id),
    transfer_date DATE NOT NULL,
    status VARCHAR(9) NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED', 'CANCELLED')),
    notes VARCHAR(500),
    cancel_reason VARCHAR(500),
    cancelled_by VARCHAR(255),
    cancelled_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK (from_store_id <> to_store_id),
    CHECK ((status = 'CANCELLED' AND cancel_reason IS NOT NULL AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)
        OR (status = 'POSTED' AND cancel_reason IS NULL AND cancelled_by IS NULL AND cancelled_at IS NULL))
);
CREATE UNIQUE INDEX stock_transfers_origin_number_uk ON stock_transfers (from_store_id, number);
CREATE INDEX stock_transfers_from_idx ON stock_transfers (from_store_id, transfer_date DESC, number DESC);
CREATE INDEX stock_transfers_to_idx ON stock_transfers (to_store_id, transfer_date DESC, number DESC);

CREATE TABLE stock_transfer_lines (
    transfer_id UUID NOT NULL REFERENCES stock_transfers(id),
    line_no INTEGER NOT NULL CHECK (line_no >= 1),
    from_product_id UUID NOT NULL REFERENCES catalog_products(id),
    to_product_id UUID NOT NULL REFERENCES catalog_products(id),
    product_name VARCHAR(120) NOT NULL,
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(12, 2),
    PRIMARY KEY (transfer_id, line_no)
);
