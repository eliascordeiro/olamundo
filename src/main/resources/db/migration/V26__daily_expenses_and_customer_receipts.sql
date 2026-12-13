-- Despesas diarias da loja (caixa) e recibos ao cliente, equivalentes aos modulos do legado Murimel.
CREATE TABLE daily_expenses (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id),
    expense_date DATE NOT NULL,
    description VARCHAR(120) NOT NULL CHECK (char_length(btrim(description)) BETWEEN 2 AND 120),
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    status VARCHAR(9) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'CANCELLED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    cancelled_by VARCHAR(255),
    cancelled_at TIMESTAMPTZ,
    CHECK ((status = 'CANCELLED' AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)
        OR (status = 'ACTIVE' AND cancelled_by IS NULL AND cancelled_at IS NULL))
);
CREATE INDEX daily_expenses_store_date_idx ON daily_expenses (store_id, expense_date, created_at, id);

CREATE TABLE customer_receipts (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id),
    number BIGINT NOT NULL CHECK (number > 0),
    customer_id UUID NOT NULL REFERENCES customers(id),
    issue_date DATE NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    description VARCHAR(300) NOT NULL DEFAULT '',
    delivery_type VARCHAR(10) NOT NULL CHECK (delivery_type IN ('NORMAL', 'ENCOMENDA')),
    payment_method VARCHAR(10) NOT NULL CHECK (payment_method IN ('CREDITO', 'DEBITO', 'DINHEIRO', 'CARNE', 'OUTROS')),
    status VARCHAR(9) NOT NULL DEFAULT 'ISSUED' CHECK (status IN ('ISSUED', 'CANCELLED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    cancelled_by VARCHAR(255),
    cancelled_at TIMESTAMPTZ,
    CHECK ((status = 'CANCELLED' AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)
        OR (status = 'ISSUED' AND cancelled_by IS NULL AND cancelled_at IS NULL))
);
CREATE UNIQUE INDEX customer_receipts_store_number_uk ON customer_receipts (store_id, number);
CREATE INDEX customer_receipts_customer_idx ON customer_receipts (customer_id);

CREATE TABLE customer_receipt_items (
    receipt_id UUID NOT NULL REFERENCES customer_receipts(id),
    line INTEGER NOT NULL CHECK (line >= 1),
    product_code VARCHAR(20),
    description VARCHAR(60) NOT NULL CHECK (char_length(btrim(description)) >= 1),
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 9999),
    PRIMARY KEY (receipt_id, line)
);
