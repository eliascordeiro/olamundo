-- Entrada de mercadoria do fornecedor: soma ao estoque da loja, atualiza o custo medio e pode gerar contas a pagar.
CREATE TABLE goods_receipts (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id),
    supplier_id UUID NOT NULL REFERENCES suppliers(id),
    document_number VARCHAR(30) NOT NULL CHECK (char_length(btrim(document_number)) >= 1),
    document_date DATE NOT NULL,
    total NUMERIC(12, 2) NOT NULL CHECK (total > 0),
    status VARCHAR(9) NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED', 'CANCELLED')),
    notes VARCHAR(500),
    cancel_reason VARCHAR(500),
    cancelled_by VARCHAR(255),
    cancelled_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK ((status = 'CANCELLED' AND cancel_reason IS NOT NULL AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)
        OR (status = 'POSTED' AND cancel_reason IS NULL AND cancelled_by IS NULL AND cancelled_at IS NULL))
);
-- A mesma nota do mesmo fornecedor nao entra duas vezes na loja, a menos que a anterior seja cancelada.
CREATE UNIQUE INDEX goods_receipts_document_uk ON goods_receipts (store_id, supplier_id, lower(document_number))
    WHERE status = 'POSTED';
CREATE INDEX goods_receipts_store_date_idx ON goods_receipts (store_id, document_date DESC, created_at DESC, id);

CREATE TABLE goods_receipt_lines (
    receipt_id UUID NOT NULL REFERENCES goods_receipts(id),
    line_no INTEGER NOT NULL CHECK (line_no >= 1),
    product_id UUID NOT NULL REFERENCES catalog_products(id),
    product_name VARCHAR(120) NOT NULL,
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(12, 2) NOT NULL CHECK (unit_cost > 0),
    line_total NUMERIC(12, 2) NOT NULL CHECK (line_total > 0),
    previous_cost NUMERIC(12, 2),
    new_cost NUMERIC(12, 2),
    PRIMARY KEY (receipt_id, line_no)
);
CREATE INDEX goods_receipt_lines_product_idx ON goods_receipt_lines (product_id);

ALTER TABLE payables ADD COLUMN receipt_id UUID REFERENCES goods_receipts(id);
CREATE INDEX payables_receipt_idx ON payables (receipt_id) WHERE receipt_id IS NOT NULL;
